package io.github.isatten.doorbellus.background

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log

/**
 * Rings from the app while one of its screens is in front (see [Ringer.APP]), as the
 * doorbell calls channel would: its sound and vibration as the user left them, the phone's
 * ringer mode, and silence in Do Not Disturb. Playing is allowed then, the app being visible.
 */
internal class AppRinger(private val context: Context) {
    private var ringing = false
    private var ringtone: Ringtone? = null
    private val vibrator = context.getSystemService(Vibrator::class.java)

    /**
     * Starts ringing. Returns false if the ringtone could not start, for the caller to ring
     * through the notification instead; true also when it is meant to stay silent.
     */
    fun start(channel: NotificationChannel?): Boolean {
        if (ringing) return true
        ringing = true
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        if (channel == null || channel.importance == NotificationManager.IMPORTANCE_NONE) return true
        if (notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return true
        val mode = context.getSystemService(AudioManager::class.java).ringerMode
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        if (mode != AudioManager.RINGER_MODE_SILENT && channel.shouldVibrate() && vibrator?.hasVibrator() == true) {
            try {
                val pattern = channel.vibrationPattern ?: longArrayOf(0, 800, 800)
                @Suppress("DEPRECATION") // ringtone vibration policy, same on every API level
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0), attributes)
            } catch (e: Exception) {
                Log.w(TAG, "Could not vibrate", e)
            }
        }

        val sound = channel.sound ?: return true // the user chose no sound
        if (mode != AudioManager.RINGER_MODE_NORMAL) return true
        return try {
            ringtone = RingtoneManager.getRingtone(context, sound)
            val tone = ringtone ?: return false
            tone.audioAttributes = attributes
            tone.isLooping = true
            tone.play()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not ring from the app", e)
            false
        }
    }

    fun stop() {
        if (!ringing) return
        ringing = false
        try {
            ringtone?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Could not stop the ringtone", e)
        } finally {
            ringtone = null
            vibrator?.cancel()
        }
    }

    private companion object {
        const val TAG = "DoorBellus"
    }
}
