package io.github.isatten.doorbellus.ui

import android.view.Surface
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.DisposableEffect
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.ui.theme.Brand
import io.github.isatten.doorbellus.sip.VideoSize
import io.github.isatten.doorbellus.video.RtspVideo
import io.github.isatten.doorbellus.video.SipVideo
import kotlinx.coroutines.delay

private val Green = Color(0xFF2E7D32)
private val Red = Color(0xFFC62828)

/**
 * Incoming / active doorbell call, hybrid video: RTSP while ringing (the door station
 * sends no SIP video before 200 OK), SIP video after answering, in sync with the audio.
 * When the call ends for any reason, including "answered on another phone", the video
 * closes with the screen.
 */
@Composable
fun CallScreen(
    call: CallState,
    config: DoorbellConfig,
    sipVideoSize: VideoSize?,
    hasSipVideo: Boolean,
    onVideoSurface: (Surface?, () -> Unit) -> Unit,
    onVideoRendered: () -> Unit,
    onAnswer: () -> Unit,
    onHangUp: () -> Unit,
    onOpenDoor: () -> Unit,
    onEndedShown: () -> Unit,
) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val title = when (call) {
        is CallState.Incoming -> stringResource(R.string.ringing, call.from)
        is CallState.Active -> stringResource(R.string.in_call, call.from)
        is CallState.Ended -> when (call.reason) {
            EndReason.ANSWERED_ELSEWHERE -> stringResource(R.string.answered_elsewhere)
            EndReason.MISSED -> stringResource(R.string.missed)
            EndReason.HUNG_UP -> stringResource(R.string.call_ended)
        }
        CallState.Idle -> ""
    }

    // Title, video and buttons stacked: nothing covers the picture (the camera's clock
    // sits on its edges).
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Text(
            title,
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .statusBarsPadding()
                .padding(16.dp),
        )

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            // After answering, video comes by SIP with the audio (lip sync). Its view sits
            // under the RTSP one, which is closed at once (frozen on its last picture, to
            // free the bandwidth) and removed when the first SIP picture is drawn.
            if (call is CallState.Active) {
                val ratio = sipVideoSize?.let { it.width.toFloat() / it.height } ?: (16f / 9f)
                SipVideo(
                    onSurface = onVideoSurface,
                    onFirstFrame = onVideoRendered,
                    modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                )
            }
            val sipVideoShown = call is CallState.Active && sipVideoSize != null
            if (call !is CallState.Ended && config.isCameraComplete && !sipVideoShown) {
                RtspVideo(
                    url = config.rtspUrl(),
                    listen = config.listen && call is CallState.Incoming,
                    onStatus = {},
                    frozen = call is CallState.Active && hasSipVideo,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Column(
            Modifier.navigationBarsPadding().padding(24.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (call) {
                is CallState.Incoming -> Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    RoundButton(stringResource(R.string.decline), R.drawable.ic_call_end, Red, onHangUp)
                    RoundButton(stringResource(R.string.answer), R.drawable.ic_call, Green, onAnswer)
                }

                // Same places as while ringing, so nothing moves: hang up where "decline"
                // was, open the door where "answer" was.
                is CallState.Active -> Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    RoundButton(stringResource(R.string.hang_up), R.drawable.ic_call_end, Red, onHangUp)
                    RoundButton(
                        stringResource(R.string.open_door), R.drawable.ic_lock_open, Brand.Yellow, onOpenDoor,
                        contentColor = Brand.Night, enabled = config.dtmfCode.isNotBlank(),
                    )
                }

                else -> Unit
            }
        }
    }

    if (call is CallState.Ended) {
        LaunchedEffect(call) {
            delay(2_000)
            onEndedShown()
        }
    }
}

/** Phone-style call button: a round icon with its label underneath, on one line. */
@Composable
private fun RoundButton(
    label: String,
    @DrawableRes icon: Int,
    color: Color,
    onClick: () -> Unit,
    contentColor: Color = Color.White,
    enabled: Boolean = true,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = contentColor),
            modifier = Modifier.size(72.dp),
        ) { Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(32.dp)) }
        Spacer(Modifier.height(8.dp))
        Text(
            label,
            color = Color.White,
            maxLines = 1,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.5f), MaterialTheme.shapes.small)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
