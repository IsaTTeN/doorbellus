package io.github.isatten.doorbellus.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import io.github.isatten.doorbellus.CallActivity
import io.github.isatten.doorbellus.MainActivity
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.sip.RegistrationState

/**
 * The notifications of the background service:
 * - the persistent one of the foreground service (minimum importance, folded away), which
 *   becomes the ongoing call (with Hang up) while a call is answered, and
 * - the incoming call, full screen over the lock screen.
 *
 * The ringtone is the incoming call channel's sound, repeated (FLAG_INSISTENT) until the
 * notification goes or the user opens the notification shade. The system plays it: since
 * Android 17 an app's own playback from a background service (e.g. started at boot) is
 * silenced unless it has while-in-use access.
 */
internal class CallNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SERVICE, context.getString(R.string.channel_service), NotificationManager.IMPORTANCE_MIN).apply {
                description = context.getString(R.string.channel_service_help)
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_CALLS, context.getString(R.string.channel_calls), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 800, 800)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        // Answered calls: a channel of their own that never rings nor pops up again.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ONGOING, context.getString(R.string.channel_ongoing), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    /** Whether the user turned the doorbell calls channel off (the app's switch is checked apart). */
    fun callsChannelBlocked(): Boolean =
        manager.getNotificationChannel(CHANNEL_CALLS)?.importance == NotificationManager.IMPORTANCE_NONE

    /**
     * The foreground service's own notification: whether the doorbell can reach us, or the
     * answered call (CallStyle, with Hang up, as Android expects for an ongoing call).
     */
    fun waiting(registration: RegistrationState, alert: CallAlert): Notification {
        if (alert is CallAlert.InCall) return ongoing(alert)
        val text = when (registration) {
            RegistrationState.Registered -> context.getString(R.string.service_ready)
            is RegistrationState.Failed -> context.getString(R.string.reg_failed, registration.reason)
            else -> context.getString(R.string.reg_progress)
        }
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun ongoing(alert: CallAlert.InCall): Notification =
        NotificationCompat.Builder(context, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.in_call, alert.from))
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(caller(alert.from), hangUp(alert.callId)))
            .setContentIntent(callScreen(alert.callId, REQUEST_SHOW))
            .setOngoing(true)
            .setSilent(true)
            .setUsesChronometer(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    /** Ringing: Answer / Decline, and the call screen at once when the phone is locked. */
    fun showIncoming(from: String, callId: Long) {
        val notification = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.ringing, from))
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    caller(from),
                    hangUp(callId),
                    callScreen(callId, REQUEST_ANSWER, answer = true),
                ),
            )
            .setContentIntent(callScreen(callId, REQUEST_SHOW))
            .setFullScreenIntent(callScreen(callId, REQUEST_FULL_SCREEN), true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .build()
            .apply { flags = flags or Notification.FLAG_INSISTENT } // ring until it is gone
        manager.notify(ID_INCOMING, notification)
    }

    fun cancelIncoming() = manager.cancel(ID_INCOMING)

    private fun caller(name: String) = Person.Builder().setName(name).setImportant(true).build()

    /*
     * Each call gets its own PendingIntents: the call id is in the intent's data, part of a
     * PendingIntent's identity, so one tapped on a stale notification still names its own
     * call (and the engine ignores it), never the next caller.
     */
    private fun callScreen(callId: Long, request: Int, answer: Boolean = false): PendingIntent =
        PendingIntent.getActivity(
            context, request,
            CallActivity.intent(context, callId, answer),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun hangUp(callId: Long): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_HANG_UP,
        Intent(context, HangUpReceiver::class.java)
            .setData(Uri.parse("doorbellus://call/$callId/hangup"))
            .putExtra(HangUpReceiver.EXTRA_CALL_ID, callId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, REQUEST_OPEN,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ID_SERVICE = 1
        const val ID_INCOMING = 2
        private const val CHANNEL_SERVICE = "service"
        private const val CHANNEL_CALLS = "calls"
        private const val CHANNEL_ONGOING = "ongoing"
        private const val REQUEST_OPEN = 0
        private const val REQUEST_SHOW = 1
        private const val REQUEST_FULL_SCREEN = 2
        private const val REQUEST_ANSWER = 3
        private const val REQUEST_HANG_UP = 4
    }
}
