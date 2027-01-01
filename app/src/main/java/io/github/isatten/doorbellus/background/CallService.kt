package io.github.isatten.doorbellus.background

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.isatten.doorbellus.DoorBellusApp
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.data.withAppLanguage
import io.github.isatten.doorbellus.history.CallHistoryWriter
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.history.sampleSize
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.RegistrationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Keeps the app alive with the SIP account registered while the app is closed, and turns
 * the engine's call state into what the phone shows: the call notification, full screen
 * over the lock screen, and the call in Telecom (TelecomCalls). The engine itself keeps the
 * phone awake during a call (CPU and Wi-Fi locks), from the moment the INVITE arrives.
 *
 * It does not own the engine: DoorBellusApp does, and registers whenever the SIP settings
 * change. This service only keeps the process (and so the registration) running, renews
 * the registration from a keep-alive alarm and shows the calls. A future push gateway
 * (Phase 5) only needs to start this service when a push arrives; the rest stays the same.
 */
class CallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notifications: CallNotifications
    private var types = 0
    private var alert: CallAlert = CallAlert.Quiet

    override fun onBind(intent: Intent?): IBinder? = null

    // Notifications in the app's language (see AppLanguage.kt).
    override fun attachBaseContext(newBase: Context) =
        super.attachBaseContext(withAppLanguage(newBase))

    override fun onCreate() {
        super.onCreate()
        running = true
        val app = application as DoorBellusApp
        notifications = CallNotifications(this).apply { createChannels() }
        notifications.cancelStopped() // listening again
        if (!setForeground(app.engine.registration.value, CallAlert.Quiet)) {
            // Not in the foreground, Android would kill the app a few seconds from now.
            Log.e(
                TAG,
                "Android refused every foreground service type: stopping the background service",
            )
            notifications.showStopped()
            stopSelf()
            return
        }
        Log.i(TAG, "Background service started")

        scope.launch {
            // Stop when the SIP account is removed; DoorBellusApp unregisters on its own.
            app.settings.config.map(::shouldRunService).first { !it }
            Log.i(TAG, "No SIP account: stopping the background service")
            stopSelf()
        }
        scope.launch {
            app.settings.config.map(::callLook).distinctUntilChanged().collect {
                notifications.look = it
            }
        }
        // The calling doorbell's name, from the settings as they are now.
        val alerts = combine(app.engine.call, app.settings.config) { call, config ->
            callAlert(call, config.doorbells)
        }
            .distinctUntilChanged()
        val keyguard = getSystemService(KeyguardManager::class.java)
        val ringings = combine(alerts, AppInFront.inFront) { alert, inFront ->
            alert to ringing(alert, inFront, locked = keyguard.isKeyguardLocked)
        }
            .distinctUntilChanged()
        scope.launch { ringings.collectLatest { (alert, ringing) -> onAlert(alert, ringing) } }
        scope.launch {
            // The call screen shows how a call ended, then clears it. If nobody saw it (a
            // missed call with the screen elsewhere), clear it here so the next one starts clean.
            app.engine.call.collectLatest {
                if (it is CallState.Ended) {
                    delay(ENDED_SHOWN_MS)
                    app.engine.acknowledgeEnded(it.id) // only that call's end
                }
            }
        }
        scope.launch {
            combine(app.engine.registration, ringings, ::Pair)
                .distinctUntilChanged()
                .collect { (registration, ringing) ->
                    setForeground(registration, ringing.first)
                }
        }
        CallHistoryWriter(
            scope = scope,
            engine = app.engine,
            config = app.settings.config,
            history = app.history,
            resolver = contentResolver,
            videoOf = app.videoRecorder::video,
            missedVideo = app.missedRecorder,
            onMissed = { record, photo -> notifyMissed(app, record, photo) },
        ).start()
        scope.launch { warnWhenOffline(app) }
        scope.launch {
            TelecomCalls(this@CallService, app.engine) { from, caller ->
                callerName(from, caller, app.settings.config.first().doorbells)
            }.run()
        }
        scheduleKeepAlive(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REPOST) {
            // Its notification was swiped away: the doorbell still rings, so show it again.
            Log.i(TAG, "Service notification swiped away: posting it again")
            setForeground((application as DoorBellusApp).engine.registration.value, alert)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        cancelKeepAlive(this)
        notifications.cancelIncoming()
        notifications.cancelOffline() // no SIP account any more: nothing to connect to
        Log.i(TAG, "Background service stopped")
        super.onDestroy()
    }

    /**
     * Warns once each time the app goes without the SIP server for the minutes chosen, and
     * takes the warning away when it is back. Timed on elapsedRealtime, which goes on while
     * the phone sleeps: a sleeping phone checks again when it wakes (the keep-alive alarm
     * wakes it at least every [KEEP_ALIVE_INTERVAL_MS]).
     */
    private suspend fun warnWhenOffline(app: DoorBellusApp) {
        var since: Long? = null // elapsedRealtime when it lost the server
        var sinceWall = 0L // the same moment, for the notification
        var warned = false
        val registered = app.engine.registration
            .map { it == RegistrationState.Registered }
            .distinctUntilChanged()
        val minutes = app.settings.config.map { it.offlineAlertMinutes }.distinctUntilChanged()
        combine(registered, minutes, ::Pair).collectLatest { (online, wait) ->
            if (online) {
                if (warned) Log.i(TAG, "SIP server reached again: offline warning removed")
                since = null
                warned = false
                notifications.cancelOffline()
                return@collectLatest
            }
            val lost = since ?: SystemClock.elapsedRealtime().also {
                since = it
                sinceWall = System.currentTimeMillis()
            }
            if (wait == 0) {
                notifications.cancelOffline()
                return@collectLatest
            }
            if (warned) return@collectLatest
            while (!offlineAlertDue(lost, SystemClock.elapsedRealtime(), wait)) {
                delay(OFFLINE_CHECK_MS)
            }
            warned = true
            Log.w(TAG, "No SIP server for $wait min: offline warning shown")
            notifications.showOffline(sinceWall)
        }
    }

    /**
     * Posts call [record]'s missed-call notification, with the caller's photo once [photo]
     * (its fetch, if any) is done: it started when the call did, so it is usually ready.
     */
    private suspend fun notifyMissed(app: DoorBellusApp, record: CallRecord, photo: Job?) {
        withTimeoutOrNull(PHOTO_WAIT_MS) { photo?.join() }
        val picture = app.history.records.value.firstOrNull { it.id == record.id }?.photo
            ?.let { name ->
                runCatching { notificationPicture(app.history.photoFile(name)) }
                    .onFailure { Log.w(TAG, "Missed call photo not read", it) }
                    .getOrNull()
            }
        Log.i(TAG, "Missed call: notified, ${if (picture != null) "with" else "without"} photo")
        notifications.showMissed(record, picture)
    }

    private fun onAlert(alert: CallAlert, ringing: Ringing) {
        Log.i(TAG, "Call alert: $alert, ringing: $ringing")
        if (alert !is CallAlert.Ring) {
            notifications.cancelIncoming()
            return
        }
        notifications.showIncoming(alert.from, alert.callId, onScreen = ringing == Ringing.SCREEN)
    }

    /**
     * (Re)posts the service notification with the types for [alert]. If Android refuses them
     * (the microphone needs the app visible), it tries without the microphone, then waiting only.
     * False if Android refused them all.
     */
    private fun setForeground(registration: RegistrationState, alert: CallAlert): Boolean {
        val micGranted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        val notification = notifications.waiting(registration, alert)
        val choices = listOf(
            serviceTypes(alert, micGranted),
            serviceTypes(alert, micGranted = false),
            serviceTypes(CallAlert.Quiet, micGranted = false),
        ).distinct()
        for (wanted in choices) {
            try {
                ServiceCompat.startForeground(
                    this,
                    CallNotifications.ID_SERVICE,
                    notification,
                    wanted,
                )
                if (wanted != types) Log.i(TAG, "Foreground service types: $wanted")
                this.alert = alert
                types = wanted
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Foreground service types $wanted refused", e)
            }
        }
        return false
    }

    companion object {
        private const val ENDED_SHOWN_MS = 5_000L // the call screen clears it after 2 s

        /** How often, while offline, the app checks whether it is time to warn. */
        private const val OFFLINE_CHECK_MS = 30_000L

        /** The longest a missed-call notification waits for the caller photo. */
        private const val PHOTO_WAIT_MS = 5_000L

        /** Sent by the service notification when it is swiped away. */
        internal const val ACTION_REPOST = "io.github.isatten.doorbellus.REPOST_NOTIFICATION"

        /** Whether the service is running in this process (the keep-alive alarm stops otherwise). */
        @Volatile
        internal var running = false
            private set

        /**
         * Starts the service if a SIP account is configured. Call it only where Android allows
         * starting a foreground service: from a visible activity, at boot, after an update, or
         * from an alarm when the app is exempt from battery optimization. False when Android
         * refused.
         */
        fun startIfConfigured(context: Context, configured: Boolean): Boolean {
            if (!configured) return false
            return try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, CallService::class.java),
                )
                true
            } catch (e: Exception) {
                Log.w(TAG, "Could not start the background service", e)
                false
            }
        }

        private fun keepAliveIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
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

/**
 * The photo in [file] for a notification's big picture: no wider than needed (a screen's
 * width), as a notification's pictures are kept in memory by the system.
 */
private fun notificationPicture(file: File): Bitmap? {
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize(bounds.outWidth, NOTIFICATION_PICTURE_WIDTH)
    }
    return BitmapFactory.decodeFile(file.path, options)
}

private const val NOTIFICATION_PICTURE_WIDTH = 1080
