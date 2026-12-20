package io.github.isatten.doorbellus.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import io.github.isatten.doorbellus.home.DoorState
import io.github.isatten.doorbellus.home.doorSensor

/** [doorSensor], read every second while on screen. */
@Composable
fun rememberDoorState(server: String, token: String, entity: String): State<DoorState?> =
    remember(server, token, entity) { doorSensor(server, token, entity) }
        .collectAsState(initial = null)
