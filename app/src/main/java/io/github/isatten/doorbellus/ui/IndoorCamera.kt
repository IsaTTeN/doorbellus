package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.home.DoorState
import io.github.isatten.doorbellus.video.RtspVideo
import io.github.isatten.doorbellus.video.rememberStreamAspect

/**
 * The doorbell's own video ([outside]) and, under it, the indoor camera when [indoorUrl] is
 * set: one above the other, the same size, neither covering the other. [below] goes right
 * under them, centred with them in the space given. Each keeps its shape and is as large as
 * fits, also when there is more width than height.
 */
@Composable
internal fun WithIndoorCamera(
    indoorUrl: String?,
    modifier: Modifier = Modifier,
    below: @Composable () -> Unit = {},
    outside: @Composable BoxScope.() -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        Box(
            Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentAlignment = Alignment.Center,
            content = outside,
        )
        if (indoorUrl != null) {
            RtspVideo(
                url = indoorUrl,
                listen = false,
                onStatus = {},
                modifier = Modifier
                    .weight(1f, fill = false)
                    .align(Alignment.CenterHorizontally)
                    .aspectRatio(rememberStreamAspect(indoorUrl)),
            )
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { below() }
    }
}

/** "Door open" / "Door closed" from the Home Assistant sensor, announced when it changes. */
@Composable
internal fun DoorIndicator(state: DoorState, modifier: Modifier = Modifier) {
    val (text, color) = when (state) {
        DoorState.OPEN -> stringResource(R.string.door_open) to Color(0xFFEF6C00)
        DoorState.CLOSED -> stringResource(R.string.door_closed) to Color(0xFF2E7D32)
        DoorState.UNKNOWN -> stringResource(R.string.door_unknown) to Color(0xFF616161)
    }
    Surface(
        color = color,
        contentColor = Color.White,
        shape = CircleShape,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}
