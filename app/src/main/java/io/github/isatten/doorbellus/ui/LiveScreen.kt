package io.github.isatten.doorbellus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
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
import io.github.isatten.doorbellus.video.RtspStatus
import io.github.isatten.doorbellus.video.RtspVideo
import io.github.isatten.doorbellus.video.VideoInfo
import io.github.isatten.doorbellus.video.VideoSource
import io.github.isatten.doorbellus.video.rememberAspect

@Composable
fun LiveScreen(
    doorbell: Doorbell,
    /** The door's sensor; null when the doorbell has none. */
    doorState: DoorState?,
    /** Show the small line with the video's source, format, size and first image time (Settings). */
    showVideoInfo: Boolean,
    onClose: () -> Unit,
    /** Calls this doorbell; null when it cannot be called (no extension, or no SIP account). */
    onCall: (() -> Unit)? = null,
) {
    BackHandler(onBack = onClose)
    var status by remember { mutableStateOf<RtspStatus>(RtspStatus.Connecting) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val text = when (val s = status) {
            RtspStatus.Connecting -> stringResource(R.string.connecting)
            is RtspStatus.Playing -> stringResource(R.string.live)
            is RtspStatus.Error -> stringResource(R.string.video_error, s.message)
        }
        // The video in the middle, the indoor camera under it as during a call, and right
        // under them what it is: clear of the system bars.
        WithIndoorCamera(
            indoorUrl = doorbell.indoorRtspUrl(),
            modifier = Modifier.align(Alignment.Center).safeDrawingPadding().fillMaxWidth(),
            below = {
                VideoBadge {
                    Text(text)
                    val s = status
                    if (showVideoInfo && s is RtspStatus.Playing) VideoInfoText(s.toInfo())
                }
            },
        ) {
            RtspVideo(
                url = doorbell.rtspUrl(),
                listen = doorbell.listen,
                onStatus = { status = it },
                modifier = Modifier.aspectRatio(rememberAspect(doorbell)),
            )
        }
        // Which doorbell this is, and whether its door is open.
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
        // Talk to whoever is at the door, and open it: a call, as if the doorbell rang. Under
        // the picture; in landscape, where the picture takes the whole height, beside it.
        if (onCall != null) {
            val wide = maxWidth > maxHeight
            Box(
                Modifier
                    .align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(if (wide) 8.dp else 24.dp), // narrow beside the picture
            ) {
                RoundButton(
                    stringResource(R.string.call_doorbell),
                    R.drawable.ic_call,
                    Green,
                    onCall,
                )
            }
        }
    }
}

/** What the RTSP picture is, once its first image is on screen. */
internal fun RtspStatus.Playing.toInfo() =
    VideoInfo(VideoSource.RTSP, codec, width, height, startupMs)
