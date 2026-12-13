package io.github.isatten.doorbellus.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import io.github.isatten.doorbellus.home.DoorState
import io.github.isatten.doorbellus.home.doorStates
import io.github.isatten.doorbellus.home.haStateUrl

/**
 * The door state from Home Assistant, read every second while [active]. Null when there
 * is nothing to show: no sensor, or Home Assistant not set up. While Home Assistant
 * cannot be reached the state is [DoorState.UNKNOWN]; the call itself is never affected.
 */
@Composable
fun rememberDoorState(
    server: String,
    token: String,
    entity: String,
    active: Boolean,
): State<DoorState?> {
    val url = if (active && token.isNotBlank()) haStateUrl(server, entity) else null
    return produceState<DoorState?>(
        initialValue = if (url == null) {
            null
        } else {
            DoorState.UNKNOWN
        },
        url,
        token,
    ) {
        if (url == null) {
            value = null
            return@produceState
        }
        value = DoorState.UNKNOWN
        doorStates(url, token.trim()).collect { value = it }
    }
}
