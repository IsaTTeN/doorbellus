package io.github.isatten.doorbellus

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.isatten.doorbellus.background.BackgroundIssue
import io.github.isatten.doorbellus.background.CallNotifications
import io.github.isatten.doorbellus.background.CallService
import io.github.isatten.doorbellus.background.backgroundIssues
import io.github.isatten.doorbellus.background.shouldRunService
import io.github.isatten.doorbellus.data.withAppLanguage
import io.github.isatten.doorbellus.history.playRecording
import io.github.isatten.doorbellus.history.shareRecording
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.ui.theme.DoorBellusTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Home, settings and live view. Never shown over the lock screen (settings hold passwords):
 * calls have their own screen, CallActivity.
 */
class MainActivity : ComponentActivity() {
    private val app get() = application as DoorBellusApp
    private var issues by mutableStateOf(emptyList<BackgroundIssue>())

    /** A call to open in the history (its missed-call notification was tapped); null once shown. */
    private var openCall by mutableStateOf<Long?>(null)

    /** Local network access last time we looked; null before the first look. */
    private var localNetworkGranted: Boolean? = null

    /** The "Allow" button of the local network card: ask again, or settings once Android won't. */
    private val localNetwork =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted && !shouldShowRequestPermissionRationale(LOCAL_NETWORK)) {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null),
                    ),
                )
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        callToShow(intent)?.let { openCall = it }
    }

    override fun onResume() {
        super.onResume()
        updateIssues() // the user may come back from the system settings
    }

    override fun attachBaseContext(newBase: Context) =
        super.attachBaseContext(withAppLanguage(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openCall = callToShow(intent)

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
                    if (it is CallState.Incoming || it is CallState.Outgoing ||
                        it is CallState.Active
                    ) {
                        startActivity(CallActivity.intent(this@MainActivity))
                    }
                }
            }
        }

        setContent {
            DoorBellusTheme {
                AskPermissionsOnce()
                MainNavigation(
                    app = app,
                    context = this,
                    issues = issues,
                    onFix = ::fix,
                    onPlay = { playRecording(app.history, it) },
                    onShare = { shareRecording(app.history, it) },
                    openCall = openCall,
                    onCallShown = { openCall = null },
                )
            }
        }
    }

    /** The runtime permissions, asked for when the screen first shows. */
    @Composable
    private fun AskPermissionsOnce() {
        val permissions = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { updateIssues() }
        LaunchedEffect(Unit) { permissions.launch(runtimePermissions()) }
    }

    private fun runtimePermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= ANDROID_17) add(LOCAL_NETWORK)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    /**
     * Rechecks what blocks background calls. When local network access has just been granted
     * (dialog or system settings), registers again at once: until now every packet was refused.
     */
    private fun updateIssues() {
        val granted = Build.VERSION.SDK_INT < ANDROID_17 ||
            ContextCompat.checkSelfPermission(this, LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
        if (localNetworkGranted == false && granted) app.engine.refresh(networkChanged = true)
        localNetworkGranted = granted
        issues = currentIssues(granted)
    }

    private fun currentIssues(localNetworkAllowed: Boolean): List<BackgroundIssue> =
        backgroundIssues(
            localNetworkAllowed = localNetworkAllowed,
            notificationsAllowed = NotificationManagerCompat.from(this).areNotificationsEnabled() &&
                !CallNotifications(this).callsChannelBlocked(),
            fullScreenAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                getSystemService(NotificationManager::class.java).canUseFullScreenIntent(),
            batteryUnrestricted = getSystemService(
                PowerManager::class.java,
            ).isIgnoringBatteryOptimizations(packageName),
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

            BackgroundIssue.FULL_SCREEN_OFF -> if (Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            ) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri)
            } else {
                // Never needed below 14.
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            }

            // Allowed on Google Play for apps that keep their own connection for calls
            // because push (FCM) cannot reach them, as here (Asterisk on the home network).
            BackgroundIssue.BATTERY_OPTIMIZED -> Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                packageUri,
            )
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "No settings screen for $issue", e)
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
    }

    companion object {
        private const val ANDROID_17 = 37

        /** Android 17+, runtime ("nearby devices"): without it the home network is blocked. */
        private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

        private const val EXTRA_CALL_ID = "call_id"

        /**
         * Opens the call history with call [callId]'s details, e.g. from its missed-call
         * notification. The id is also in the data, part of a PendingIntent's identity, so each
         * call's notification keeps its own.
         */
        fun showCall(context: Context, callId: Long): Intent =
            Intent(context, MainActivity::class.java)
                .setData(Uri.parse("doorbellus://history/$callId"))
                .putExtra(EXTRA_CALL_ID, callId)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )

        private fun callToShow(intent: Intent?): Long? =
            intent?.getLongExtra(EXTRA_CALL_ID, -1L)?.takeIf { it >= 0 }
    }
}
