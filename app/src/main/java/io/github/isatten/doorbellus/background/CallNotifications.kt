package io.github.isatten.doorbellus.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import io.github.isatten.doorbellus.CallActivity
import io.github.isatten.doorbellus.MainActivity
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.sip.RegistrationState

/**
 * The two notifications of the background service:
 * - the persistent one of the foreground service (minimum importance, folded away), and
 * - the incoming call, full screen over the lock screen.
 *
 * The ringtone is played by the engine (Ringer), not by the channel, so it loops for as
 * long as the doorbell rings; the channel only vibrates.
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
                setSound(null, null)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 800, 800)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    /** The foreground service's own notification: whether the doorbell can reach us. */
    fun waiting(registration: RegistrationState, alert: CallAlert): Notification {
        val text = when {
            alert is CallAlert.InCall -> context.getString(R.string.in_call, alert.from)
            registration == RegistrationState.Registered -> context.getString(R.string.service_ready)
            registration is RegistrationState.Failed -> context.getString(R.string.reg_failed, registration.reason)
            else -> context.getString(R.string.reg_progress)
        }
        val target = if (alert is CallAlert.InCall) callScreen(REQUEST_SHOW) else openApp()
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text)
            .setContentIntent(target)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(if (alert is CallAlert.InCall) NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** Ringing: Answer / Decline, and the call screen at once when the phone is locked. */
    fun showIncoming(from: String) {
        val caller = Person.Builder().setName(from).setImportant(true).build()
        val decline = PendingIntent.getBroadcast(
            context, REQUEST_DECLINE,
            Intent(context, DeclineReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.ringing, from))
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, decline, callScreen(REQUEST_ANSWER, answer = true)))
            .setContentIntent(callScreen(REQUEST_SHOW))
            .setFullScreenIntent(callScreen(REQUEST_FULL_SCREEN), true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .build()
            .apply { flags = flags or Notification.FLAG_INSISTENT } // vibrate until it stops ringing
        manager.notify(ID_INCOMING, notification)
    }

    fun cancelIncoming() = manager.cancel(ID_INCOMING)

    private fun callScreen(request: Int, answer: Boolean = false): PendingIntent = PendingIntent.getActivity(
        context, request,
        CallActivity.intent(context, answer),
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
        private const val REQUEST_OPEN = 0
        private const val REQUEST_SHOW = 1
        private const val REQUEST_FULL_SCREEN = 2
        private const val REQUEST_ANSWER = 3
        private const val REQUEST_DECLINE = 4
    }
}
