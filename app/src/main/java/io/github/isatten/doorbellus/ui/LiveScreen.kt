package io.github.isatten.doorbellus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.home.DoorState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import io.github.isatten.doorbellus.video.RtspStatus
import io.github.isatten.doorbellus.video.CAMERA_ASPECT
import io.github.isatten.doorbellus.video.RtspVideo

@Composable
fun LiveScreen(
    doorbell: Doorbell,
    /** The door's sensor; null when the doorbell has none. */
    doorState: DoorState?,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    var status by remember { mutableStateOf<RtspStatus>(RtspStatus.Connecting) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // The indoor camera small over the doorbell's video, as during a call.
        WithIndoorCamera(
            indoorUrl = doorbell.indoorRtspUrl(),
            swapKey = doorbell.id,
            modifier = Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(CAMERA_ASPECT),
        ) {
            RtspVideo(
                url = doorbell.rtspUrl(),
                listen = doorbell.listen,
                onStatus = { status = it },
                modifier = Modifier.fillMaxWidth().aspectRatio(CAMERA_ASPECT),
            )
        }
        val text = when (val s = status) {
            RtspStatus.Connecting -> stringResource(R.string.connecting)
            is RtspStatus.Playing -> stringResource(R.string.first_frame_ms, s.startupMs)
            is RtspStatus.Error -> stringResource(R.string.video_error, s.message)
        }
        // Which doorbell this is (#17), and whether its door is open.
        Column(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                doorbell.name.ifBlank { stringResource(R.string.default_doorbell_name) },
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
            )
            if (doorState != null) DoorIndicator(doorState)
        }
        Surface(
            color = Color.Black.copy(alpha = 0.6f),
            contentColor = Color.White,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.align(Alignment.BottomCenter).padding(32.dp),
        ) {
            Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}
