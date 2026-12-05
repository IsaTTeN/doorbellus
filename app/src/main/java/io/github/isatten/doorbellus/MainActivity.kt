package io.github.isatten.doorbellus

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.DoorbellSettings
import io.github.isatten.doorbellus.ui.LiveScreen
import io.github.isatten.doorbellus.ui.SettingsScreen
import io.github.isatten.doorbellus.ui.theme.DoorBellusTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val settings = DoorbellSettings(applicationContext)
        setContent {
            DoorBellusTheme {
                val saved by settings.config.collectAsStateWithLifecycle(initialValue = null)
                var watching by remember { mutableStateOf<DoorbellConfig?>(null) }
                val scope = rememberCoroutineScope()

                val live = watching
                if (live != null) {
                    LiveScreen(live, onClose = { watching = null })
                } else {
                    Scaffold(Modifier.fillMaxSize()) { padding ->
                        saved?.let { initial ->
                            SettingsScreen(
                                initial = initial,
                                onWatch = { config ->
                                    scope.launch { settings.save(config) }
                                    watching = config
                                },
                                modifier = Modifier.padding(padding),
                            )
                        }
                    }
                }
            }
        }
    }
}
