package io.github.isatten.doorbellus.sip

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log

/**
 * Keeps the phone awake from the moment an INVITE arrives until the call ends, like
 * liblinphone does around its SIP transactions: the CPU, so it rings even if the phone
 * woke up only for that packet, and Wi-Fi out of power save, so audio and video do not stall.
 */
internal class CallLocks(context: Context) {
    private val cpu = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DoorBellus:call")
        .apply { setReferenceCounted(false) }

    // Since Android 14 a HIGH_PERF lock is turned into LOW_LATENCY, which only acts with the
    // screen on and the app in front: true for the call screen, which keeps the screen on.
    private val wifi = context.getSystemService(WifiManager::class.java).createWifiLock(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        },
        "DoorBellus:call",
    ).apply { setReferenceCounted(false) }

    fun acquire() {
        cpu.acquire(MAX_CALL_MS)
        // Best effort: the call works without it.
        runCatching { wifi.acquire() }.onFailure { Log.w(TAG, "No Wi-Fi lock", it) }
    }

    fun release() {
        runCatching { if (cpu.isHeld) cpu.release() }
        runCatching { if (wifi.isHeld) wifi.release() }
    }

    private companion object {
        const val MAX_CALL_MS = 60 * 60 * 1000L // safety net if a call never ends
    }
}
