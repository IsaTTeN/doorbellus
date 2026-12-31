package io.github.isatten.doorbellus.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import io.github.isatten.doorbellus.CallActivity
import io.github.isatten.doorbellus.MainActivity
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.sip.RegistrationState
import java.util.Date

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
 *
 * While one of the app's screens is in front and the phone is unlocked, the call screen is
 * already showing: the incoming call notification would only cover it as a heads-up. Then
 * it moves to a channel with the same sound and no heads-up and keeps ringing under the
 * call screen (Ringing.SCREEN), so the volume buttons still silence it.
 */
internal class CallNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** Name and button colours from the settings, kept current by CallService. */
    @Volatile
    var look = CallLook()

    fun createChannels() {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SERVICE,
                context.getString(R.string.channel_service),
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = context.getString(R.string.channel_service_help)
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CALLS,
                context.getString(R.string.channel_calls),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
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
        // The same ringing call once its call screen is open (View): as loud, but no heads-up
        // over that screen. Same sound and vibration as the calls channel as the user left it.
        val calls = manager.getNotificationChannel(CHANNEL_CALLS)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CALLS_ON_SCREEN,
                context.getString(R.string.channel_calls_on_screen),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                setSound(
                    calls?.sound ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                enableVibration(calls?.shouldVibrate() ?: true)
                vibrationPattern = calls?.vibrationPattern ?: longArrayOf(0, 800, 800)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        // Answered calls: a channel of their own that never rings nor pops up again.
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ONGOING,
                context.getString(R.string.channel_ongoing),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        // Missed doorbell calls: an ordinary notification, one per call, with who rang.
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MISSED,
                context.getString(R.string.channel_missed),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.channel_missed_help)
                // The doorbell's picture stays off the lock screen: see showMissed.
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        // No SIP server for a while: the doorbell cannot ring here until it comes back.
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_OFFLINE,
                context.getString(R.string.channel_offline),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.channel_offline_help) },
        )
        // "Stopped listening": the app was closed and the doorbell can no longer ring.
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_STOPPED,
                context.getString(R.string.channel_stopped),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    /** Whether the user turned the doorbell calls channel off (the app's switch is checked apart). */
    fun callsChannelBlocked(): Boolean =
        manager.getNotificationChannel(CHANNEL_CALLS)?.importance ==
            NotificationManager.IMPORTANCE_NONE

    /**
     * The foreground service's own notification: whether the doorbell can reach us, or the
     * answered call (CallStyle, with Hang up, as Android expects for an ongoing call).
     */
    fun waiting(registration: RegistrationState, alert: CallAlert): Notification {
        if (alert is CallAlert.InCall) return ongoing(alert)
        val text = when (registration) {
            RegistrationState.Registered -> context.getString(R.string.service_ready)
            is RegistrationState.Failed -> context.getString(
                R.string.reg_failed,
                registration.reason,
            )
            else -> context.getString(R.string.reg_progress)
        }
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text)
            .setContentIntent(openApp())
            // Swiped away (Android 14+ allows it even when ongoing): CallService posts it again.
            .setDeleteIntent(dismissed())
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
            .setContentTitle(
                context.getString(
                    if (alert.calling) R.string.calling else R.string.in_call,
                    alert.from,
                ),
            )
            .setStyle(
                NotificationCompat.CallStyle.forOngoingCall(
                    caller(alert.from),
                    hangUp(alert.callId), // also cancels our call to the doorbell
                ),
            )
            .setContentIntent(callScreen(alert.callId, REQUEST_SHOW))
            .setOngoing(true)
            .setSilent(true)
            // The talk time, from when the door station answered (posted anew then).
            .setUsesChronometer(!alert.calling)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    /**
     * Ringing: Answer / Decline / View, and the call screen at once when the phone is locked.
     *
     * [onScreen]: the call screen is in front, unlocked: the app was open when the call came,
     * or the user tapped View. Posted, or updated (not replaced), on a channel without
     * heads-up: the heads-up over the call screen
     * goes away while the ringtone, an insistent sound, goes on without restarting, and the
     * volume buttons still silence it (Android silences notification sounds itself; while a
     * Telecom call rings, those buttons never reach the app).
     */
    fun showIncoming(from: String, callId: Long, onScreen: Boolean = false) {
        if (onScreen) {
            try {
                manager.notify(
                    ID_INCOMING,
                    incoming(
                        CHANNEL_CALLS_ON_SCREEN,
                        from,
                        callId,
                    ).withFullScreen(callId).build().ringing(),
                )
                return
            } catch (e: Exception) {
                // Better a heads-up over the call screen than no ringing notification.
                Log.w(TAG, "Could not move the ringing call off heads-up", e)
            }
        }
        manager.notify(
            ID_INCOMING,
            incoming(
                CHANNEL_CALLS,
                from,
                callId,
            ).withFullScreen(callId).setPriority(NotificationCompat.PRIORITY_MAX).build().ringing(),
        )
    }

    /**
     * The call screen at once when the phone is locked. An incoming CallStyle that is not the
     * service's own notification must have it, or Android refuses to post it.
     */
    private fun NotificationCompat.Builder.withFullScreen(callId: Long) =
        setFullScreenIntent(callScreen(callId, REQUEST_FULL_SCREEN), true)

    /** Insistent: rings until the notification is gone. */
    private fun Notification.ringing() = apply { flags = flags or Notification.FLAG_INSISTENT }

    /**
     * A ringing call: Answer, Decline, and View (unless switched off in Settings), which opens
     * the call screen without answering, to see who is at the door first. Tapping the
     * notification does the same.
     */
    private fun incoming(channel: String, from: String, callId: Long): NotificationCompat.Builder {
        val show = callScreen(callId, REQUEST_SHOW)
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.ringing, from))
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    caller(from),
                    hangUp(callId),
                    callScreen(callId, REQUEST_ANSWER, answer = true),
                ).also { style ->
                    // not apply {}: Style has a method of its own called apply
                    style.setIsVideo(look.video)
                },
            )
            .setContentIntent(show)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
        if (look.view) {
            builder.addAction(
                NotificationCompat.Action.Builder(
                    null,
                    context.getString(R.string.view_call),
                    show,
                ).build(),
            )
        }
        return builder
    }

    fun cancelIncoming() = manager.cancel(ID_INCOMING)

    private fun caller(from: String) = Person.Builder().setName(from).setImportant(true).build()

    /*
     * Each call gets its own PendingIntents: the call id is in the intent's data, part of a
     * PendingIntent's identity, so one tapped on a stale notification still names its own
     * call (and the engine ignores it), never the next caller.
     */
    private fun callScreen(callId: Long, request: Int, answer: Boolean = false): PendingIntent =
        PendingIntent.getActivity(
            context,
            request,
            CallActivity.intent(context, callId, answer),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun hangUp(callId: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_HANG_UP,
        Intent(context, HangUpReceiver::class.java)
            .setData(Uri.parse("doorbellus://call/$callId/hangup"))
            .putExtra(HangUpReceiver.EXTRA_CALL_ID, callId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun dismissed(): PendingIntent = PendingIntent.getService(
        context,
        REQUEST_DISMISSED,
        Intent(context, CallService::class.java).setAction(CallService.ACTION_REPOST),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * The app was closed by the system with a SIP account set: the doorbell cannot ring until
     * it is opened. Tapping it opens the app, which starts the service again.
     */
    fun showStopped() {
        val text = context.getString(R.string.stopped_listening_text)
        manager.notify(
            ID_STOPPED,
            NotificationCompat.Builder(context, CHANNEL_STOPPED)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.stopped_listening))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build(),
        )
    }

    fun cancelStopped() = manager.cancel(ID_STOPPED)

    /**
     * The app has not reached the SIP server since [sinceMillis] (wall clock): doorbell calls
     * cannot ring here. One per loss of connection; [cancelOffline] once it is back.
     */
    fun showOffline(sinceMillis: Long) {
        val since = DateFormat.getTimeFormat(context).format(Date(sinceMillis))
        val text = context.getString(R.string.offline_text, since)
        manager.notify(
            ID_OFFLINE,
            NotificationCompat.Builder(context, CHANNEL_OFFLINE)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.offline_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openApp())
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .build(),
        )
    }

    fun cancelOffline() = manager.cancel(ID_OFFLINE)

    /**
     * Call [record] rang and nobody answered: the doorbell's name and when, with [picture]
     * (the snapshot taken when it started ringing) if there is one. Tapping it opens the call
     * in the history. On the lock screen only the name shows, not who was at the door.
     */
    fun showMissed(record: CallRecord, picture: Bitmap?) {
        val title = record.doorbellName.ifBlank { context.getString(R.string.missed) }
        val text = context.getString(R.string.missed)
        val open = PendingIntent.getActivity(
            context,
            REQUEST_MISSED,
            MainActivity.showCall(context, record.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun base() = NotificationCompat.Builder(context, CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setWhen(record.startedAt)
            .setShowWhen(true)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
        val notification = base()
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().build())
            .apply {
                if (picture != null) {
                    setLargeIcon(picture)
                    setStyle(
                        NotificationCompat.BigPictureStyle()
                            .bigPicture(picture)
                            .bigLargeIcon(null as Bitmap?),
                    )
                }
            }
            .build()
        try {
            manager.notify(TAG_MISSED, record.id.toInt(), notification)
        } catch (e: Exception) {
            Log.w(TAG, "Could not show the missed call", e)
        }
    }

    /** Removes every missed-call notification: the history is open, where they all are. */
    fun cancelMissed() {
        runCatching {
            manager.activeNotifications.filter { it.tag == TAG_MISSED }
                .forEach { manager.cancel(TAG_MISSED, it.id) }
        }
    }
    companion object {
        const val ID_SERVICE = 1
        const val ID_INCOMING = 2
        private const val ID_STOPPED = 3
        private const val ID_OFFLINE = 4
        private const val CHANNEL_SERVICE = "service"
        private const val CHANNEL_CALLS = "calls"
        private const val CHANNEL_CALLS_ON_SCREEN = "calls_on_screen"
        private const val CHANNEL_ONGOING = "ongoing"
        private const val CHANNEL_STOPPED = "stopped"
        private const val CHANNEL_MISSED = "missed"
        private const val CHANNEL_OFFLINE = "offline"
        private const val TAG_MISSED = "missed"
        private const val REQUEST_OPEN = 0
        private const val REQUEST_SHOW = 1
        private const val REQUEST_FULL_SCREEN = 2
        private const val REQUEST_ANSWER = 3
        private const val REQUEST_HANG_UP = 4
        private const val REQUEST_DISMISSED = 5
        private const val REQUEST_MISSED = 6
    }
}
