package io.github.isatten.doorbellus.log

import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.net.Inet4Address

/**
 * Watches the network and the device's power state and writes what changes to the log
 * (tag "DoorBellus"), so it reaches logcat and the log server like any other line.
 * Also keeps the latest [network] for the fields of every uploaded line.
 *
 * Wi-Fi quality comes from a separate Wi-Fi callback: when a VPN is the default
 * network, the default network's details are the VPN's, not the Wi-Fi's.
 */
class PhoneMonitor(private val context: Context, private val onNetworkChange: () -> Unit) {
    @Volatile var network: NetworkSnapshot? = null
        private set

    @Volatile var screenOn: Boolean = true
        private set

    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    private var defaultCaps: NetworkCapabilities? = null
    private var defaultLink: LinkProperties? = null
    private var wifi: WifiInfo? = null
    private var logged: NetworkSnapshot? = null
    private var lastDevice: DeviceSnapshot? = null

    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            update { defaultCaps = caps }
        }

        override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
            update { defaultLink = link }
        }

        override fun onLost(network: Network) {
            update {
                defaultCaps = null
                defaultLink = null
            }
        }
    }

    // FLAG_INCLUDE_LOCATION_INFO not set: no SSID/BSSID, but RSSI, frequency and speed.
    private val wifiCallback = if (Build.VERSION.SDK_INT >= 31) {
        object : ConnectivityManager.NetworkCallback(0) {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                update { wifi = caps.transportInfo as? WifiInfo }
            }

            override fun onLost(network: Network) {
                update { wifi = null }
            }
        }
    } else {
        null
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            logDevice(intent.action?.substringAfterLast('.') ?: "change")
        }
    }

    fun start() {
        cm.registerDefaultNetworkCallback(defaultCallback)
        wifiCallback?.let {
            cm.registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(
                    NetworkCapabilities.TRANSPORT_WIFI,
                ).build(),
                it,
            )
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        logDevice("start")
    }

    fun stop() {
        runCatching { cm.unregisterNetworkCallback(defaultCallback) }
        wifiCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        runCatching { context.unregisterReceiver(receiver) }
    }

    /** Periodic line with the whole state, so any time window has it nearby. */
    fun logSnapshot() {
        Log.i(TAG, "State: network ${network?.describe() ?: "unknown"}; ${device().describe()}")
    }

    @Synchronized
    private fun update(change: () -> Unit) {
        change()
        val caps = defaultCaps
        val snapshot = if (caps == null) {
            NetworkSnapshot("none")
        } else {
            val w = wifi.takeIf {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
            NetworkSnapshot(
                transports = transportNames(caps),
                vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                addresses = defaultLink?.linkAddresses.orEmpty()
                    .map { it.address }
                    .sortedBy { if (it is Inet4Address) 0 else 1 }
                    .mapNotNull { it.hostAddress?.substringBefore('%') },
                wifiRssi = w?.rssi?.takeIf { it > -127 },
                wifiMhz = w?.frequency?.takeIf { it > 0 },
                wifiLinkMbps = w?.linkSpeed?.takeIf { it > 0 },
            )
        }
        network = snapshot
        val before = logged
        if (snapshot.differsNotably(before)) {
            logged = snapshot
            Log.i(
                TAG,
                "Network: ${snapshot.describe()}" +
                    (before?.let { " (was ${it.describe()})" } ?: ""),
            )
            if (before != null &&
                (before.transports != snapshot.transports || before.addresses != snapshot.addresses)
            ) {
                onNetworkChange()
            }
        }
    }

    @Synchronized
    private fun logDevice(reason: String) {
        val now = device()
        screenOn = now.screenOn
        if (now != lastDevice) Log.i(TAG, "Device ($reason): ${now.describe()}")
        lastDevice = now
    }

    private fun device(): DeviceSnapshot {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val usage = context.getSystemService(UsageStatsManager::class.java)
        return DeviceSnapshot(
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            charging = plugged,
            screenOn = power.isInteractive,
            dozing = power.isDeviceIdleMode,
            powerSave = power.isPowerSaveMode,
            batteryOptimizationExempt = power.isIgnoringBatteryOptimizations(context.packageName),
            standbyBucket = standbyBucketName(usage.appStandbyBucket),
        )
    }

    private fun transportNames(caps: NetworkCapabilities): String = listOf(
        NetworkCapabilities.TRANSPORT_VPN to "vpn",
        NetworkCapabilities.TRANSPORT_WIFI to "wifi",
        NetworkCapabilities.TRANSPORT_CELLULAR to "cellular",
        NetworkCapabilities.TRANSPORT_ETHERNET to "ethernet",
        NetworkCapabilities.TRANSPORT_BLUETOOTH to "bluetooth",
    ).filter { caps.hasTransport(it.first) }.joinToString(",") { it.second }.ifEmpty { "other" }

    private companion object {
        const val TAG = "DoorBellus"
    }
}
