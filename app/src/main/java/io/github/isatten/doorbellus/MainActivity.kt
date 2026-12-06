package io.github.isatten.doorbellus

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.ui.CallScreen
import io.github.isatten.doorbellus.ui.HomeScreen
import io.github.isatten.doorbellus.ui.LiveScreen
import io.github.isatten.doorbellus.ui.SettingsScreen
import io.github.isatten.doorbellus.ui.theme.DoorBellusTheme
import kotlinx.coroutines.launch

private enum class Screen { Home, Settings, Live }

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        // Android may cut the app's network while it is in the background (Phase 1 has no service).
        (application as DoorBellusApp).engine.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Show the call over the lock screen while the app is open (Phase 1).
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val app = application as DoorBellusApp

        setContent {
            DoorBellusTheme {
                val config by app.settings.config.collectAsStateWithLifecycle(initialValue = null)
                val registration by app.engine.registration.collectAsStateWithLifecycle()
                val call by app.engine.call.collectAsStateWithLifecycle()
                val videoSize by app.engine.videoSize.collectAsStateWithLifecycle()
                val hasSipVideo by app.engine.hasSipVideo.collectAsStateWithLifecycle()
                var screen by remember { mutableStateOf(Screen.Home) }
                val scope = rememberCoroutineScope()

                val micPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { }
                LaunchedEffect(Unit) { micPermission.launch(Manifest.permission.RECORD_AUDIO) }

                val cfg = config ?: return@DoorBellusTheme
                when {
                    call != CallState.Idle -> CallScreen(
                        call = call,
                        config = cfg,
                        sipVideoSize = videoSize,
                        hasSipVideo = hasSipVideo,
                        onVideoSurface = app.engine::setVideoSurface,
                        onVideoRendered = app.engine::videoRendered,
                        onAnswer = app.engine::answer,
                        onHangUp = app.engine::hangUp,
                        onOpenDoor = { app.engine.sendDtmf(cfg.dtmfCode) },
                        onEndedShown = app.engine::acknowledgeEnded,
                    )

                    screen == Screen.Live -> LiveScreen(cfg, onClose = { screen = Screen.Home })

                    else -> Scaffold(Modifier.fillMaxSize()) { padding ->
                        if (screen == Screen.Settings) {
                            BackHandler { screen = Screen.Home }
                            SettingsScreen(
                                initial = cfg,
                                onSave = {
                                    scope.launch { app.settings.save(it) }
                                    screen = Screen.Home
                                },
                                modifier = Modifier.padding(padding),
                            )
                        } else {
                            HomeScreen(
                                registration = registration,
                                canWatch = cfg.isCameraComplete,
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
}
