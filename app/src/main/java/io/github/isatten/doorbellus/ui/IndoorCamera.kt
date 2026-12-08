package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.home.DoorState
import io.github.isatten.doorbellus.video.CAMERA_ASPECT
import io.github.isatten.doorbellus.video.RtspVideo

/** Share of the video area's width taken by the small camera. */
private const val SMALL_VIDEO_WIDTH = 0.38f

/**
 * The doorbell's own video ([outside]) and, when [indoorUrl] is set, the indoor camera small
 * over it, at the top right; a tap swaps them. Both keep their place in the tree and only
 * their size changes, so neither video restarts on a swap. [swapKey] resets the swap (a new
 * call starts with the doorbell's video large).
 */
@Composable
internal fun WithIndoorCamera(
    indoorUrl: String?,
    swapKey: Any?,
    modifier: Modifier = Modifier,
    outside: @Composable BoxScope.() -> Unit,
) {
    var indoorLarge by remember(swapKey) { mutableStateOf(false) }
    val outsideSmall = indoorUrl != null && indoorLarge
    val smallSlot = Modifier
        .padding(12.dp)
        .fillMaxWidth(SMALL_VIDEO_WIDTH)
        .aspectRatio(CAMERA_ASPECT)
        .zIndex(1f)
        .border(1.dp, Color.White.copy(alpha = 0.7f))
    Box(modifier) {
        Box(
            if (outsideSmall) smallSlot.align(Alignment.TopEnd) else Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
            content = outside,
        )
        if (indoorUrl != null) {
            Box(
                if (outsideSmall) Modifier.fillMaxSize() else smallSlot.align(Alignment.TopEnd),
                contentAlignment = Alignment.Center,
            ) {
                // A TextureView: it stacks over the other video, which may be a SurfaceView.
                RtspVideo(
                    url = indoorUrl,
                    listen = false,
                    onStatus = {},
                    modifier = Modifier.fillMaxWidth().aspectRatio(CAMERA_ASPECT),
                    textureView = true,
                )
            }
            // Over the small video (an Android view takes no Compose clicks): swaps them.
            val swap = stringResource(R.string.swap_cameras)
            Box(
                smallSlot
                    .align(Alignment.TopEnd)
                    .zIndex(2f)
                    .clickable(onClickLabel = swap) { indoorLarge = !indoorLarge }
                    .semantics { contentDescription = swap },
            )
        }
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
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
    }
}
