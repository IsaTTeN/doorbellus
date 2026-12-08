package io.github.isatten.doorbellus

import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.isatten.doorbellus.background.BackgroundIssue
import io.github.isatten.doorbellus.background.CallNotifications
import io.github.isatten.doorbellus.background.CallService
import io.github.isatten.doorbellus.background.backgroundIssues
import io.github.isatten.doorbellus.background.shouldRunService
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.ui.HomeScreen
import io.github.isatten.doorbellus.ui.LiveScreen
import io.github.isatten.doorbellus.ui.SettingsScreen
import io.github.isatten.doorbellus.ui.theme.DoorBellusTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private enum class Screen { Home, Settings, Live }

/**
 * Home, settings and live view. Never shown over the lock screen (settings hold passwords):
 * calls have their own screen, CallActivity.
 */
class MainActivity : ComponentActivity() {
    private val app get() = application as DoorBellusApp
    private var issues by mutableStateOf(emptyList<BackgroundIssue>())

    /** Local network access last time we looked; null before the first look. */
    private var localNetworkGranted: Boolean? = null

    /** The "Allow" button of the local network card: ask again, or settings once Android won't. */
    private val localNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !shouldShowRequestPermissionRationale(LOCAL_NETWORK)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        updateIssues()
    }

    override fun onStart() {
        super.onStart()
        // Android may cut the app's network while it is in the background.
        app.engine.refresh()
    }

    override fun onStop() {
        app.settingsSaver.flush() // e.g. Home pressed in the middle of typing in Settings
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        updateIssues() // the user may come back from the system settings
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Wait for the doorbell in the background whenever there is a SIP account. Starting
        // a foreground service is allowed now, while this screen is visible.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.settings.config.map(::shouldRunService).distinctUntilChanged().collect {
                    CallService.startIfConfigured(this@MainActivity, it)
                }
            }
        }
        // A call while the app is open: show its screen.
        lifecycleScope.launch {
            // STARTED, not RESUMED: the service rings from the app (no heads-up) whenever it
            // is visible, also under a dialog or in split screen.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.engine.call.collect {
                    if (it is CallState.Incoming || it is CallState.Active) {
                        startActivity(CallActivity.intent(this@MainActivity))
                    }
                }
            }
        }

        setContent {
            DoorBellusTheme {
                val config by app.settings.config.collectAsStateWithLifecycle(initialValue = null)
                val registration by app.engine.registration.collectAsStateWithLifecycle()
                val call by app.engine.call.collectAsStateWithLifecycle()
                var screen by remember { mutableStateOf(Screen.Home) }

                val permissions = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) { updateIssues() }
                LaunchedEffect(Unit) { permissions.launch(runtimePermissions()) }

                // The call screen takes over: close the live view (it holds its own RTSP stream).
                LaunchedEffect(call) { if (call != CallState.Idle && screen == Screen.Live) screen = Screen.Home }

                val cfg = config ?: return@DoorBellusTheme
                when (screen) {
                    Screen.Live -> LiveScreen(cfg.doorbell, onClose = { screen = Screen.Home })

                    else -> Scaffold(Modifier.fillMaxSize()) { padding ->
                        if (screen == Screen.Settings) {
                            BackHandler { screen = Screen.Home }
                            // Whatever is still waiting is stored on leaving, however that happens.
                            DisposableEffect(Unit) { onDispose { app.settingsSaver.flush() } }
                            SettingsScreen(
                                initial = cfg,
                                onChange = app.settingsSaver::edit,
                                onBack = { screen = Screen.Home },
                                modifier = Modifier.padding(padding),
                            )
                        } else {
                            HomeScreen(
                                registration = registration,
                                sipOff = !cfg.sipEnabled,
                                issues = if (shouldRunService(cfg)) issues else emptyList(),
                                onFix = ::fix,
                                canWatch = cfg.doorbell.isCameraComplete,
                                onWatch = { screen = Screen.Live },
                                onSettings = { screen = Screen.Settings },
                                modifier = Modifier.padding(padding),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun runtimePermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= ANDROID_17) add(LOCAL_NETWORK)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    /**
     * Rechecks what blocks background calls. When local network access has just been granted
     * (dialog or system settings), registers again at once: until now every packet was refused.
     */
    private fun updateIssues() {
        val granted = Build.VERSION.SDK_INT < ANDROID_17 ||
            ContextCompat.checkSelfPermission(this, LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
        if (localNetworkGranted == false && granted) app.engine.refresh(networkChanged = true)
        localNetworkGranted = granted
        issues = currentIssues(granted)
    }

    private fun currentIssues(localNetworkAllowed: Boolean): List<BackgroundIssue> = backgroundIssues(
        localNetworkAllowed = localNetworkAllowed,
        notificationsAllowed = NotificationManagerCompat.from(this).areNotificationsEnabled() &&
            !CallNotifications(this).callsChannelBlocked(),
        fullScreenAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            getSystemService(NotificationManager::class.java).canUseFullScreenIntent(),
        batteryUnrestricted = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
    )

    /** Opens the system screen that fixes [issue]. */
    private fun fix(issue: BackgroundIssue) {
        val packageUri = Uri.fromParts("package", packageName, null)
        val intent = when (issue) {
            BackgroundIssue.LOCAL_NETWORK_OFF -> {
                localNetwork.launch(LOCAL_NETWORK)
                return
            }

            BackgroundIssue.NOTIFICATIONS_OFF -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

            BackgroundIssue.FULL_SCREEN_OFF -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri) // never needed below 14
            }

            // Allowed on Google Play for apps that keep their own connection for calls
            // because push (FCM) cannot reach them, as here (Asterisk on the home network).
            BackgroundIssue.BATTERY_OPTIMIZED -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Log.w("DoorBellus", "No settings screen for $issue", e)
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
    }

    private companion object {
        const val ANDROID_17 = 37

        /** Android 17+, runtime ("nearby devices"): without it the home network is blocked. */
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}
