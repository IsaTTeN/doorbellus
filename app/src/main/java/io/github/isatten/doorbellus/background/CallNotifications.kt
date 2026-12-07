package io.github.isatten.doorbellus.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.sip.RegistrationState

/**
 * The notifications of the background service:
 * - the persistent one of the foreground service (minimum importance, folded away), which
 *   becomes the ongoing call (CallStyle with Hang up, own silent channel) once answered, and
 * - the incoming call: CallStyle with Answer / Decline, full screen over the lock screen.
 *
 * The ringtone is the incoming call channel's sound, repeated with FLAG_INSISTENT: the
 * system plays it, since Android 17 silences a background service's own playback.
 *
 * Skeleton: only the plain service notification works; the rest is STUB(step 2).
 */
internal class CallNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** STUB(step 2): also the "calls" channel (ringtone sound, vibration) and "ongoing" (silent). */
    fun createChannels() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SERVICE, context.getString(R.string.channel_service), NotificationManager.IMPORTANCE_MIN),
        )
    }

    /** STUB(step 2): whether the user turned the "calls" channel off. */
    fun callsChannelBlocked(): Boolean = false

    /**
     * The foreground service's own notification: whether the doorbell can reach us.
     *
     * STUB(step 2): text from [registration], tap opens the app, and while [alert] is
     * InCall the ongoing CallStyle notification with Hang up instead.
     */
    fun waiting(registration: RegistrationState, alert: CallAlert): Notification =
        NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.service_ready))
            .setOngoing(true)
            .setSilent(true)
            .build()

    /**
     * Ringing: Answer / Decline, and the call screen at once when the phone is locked.
     *
     * STUB(step 2): CallStyle.forIncomingCall, full-screen intent to CallActivity,
     * FLAG_INSISTENT, PendingIntents that carry [callId] in their data.
     */
    fun showIncoming(from: String, callId: Long) = Unit

    fun cancelIncoming() = manager.cancel(ID_INCOMING)

    companion object {
        const val ID_SERVICE = 1
        const val ID_INCOMING = 2
        private const val CHANNEL_SERVICE = "service"
    }
}
