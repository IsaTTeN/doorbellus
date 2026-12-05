package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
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
import io.github.isatten.doorbellus.video.RtspVideo
import kotlinx.coroutines.delay

private val Green = Color(0xFF2E7D32)
private val Red = Color(0xFFC62828)

/**
 * Incoming / active doorbell call. Video comes from RTSP (hybrid mode, step 3
 * switches to SIP video after answering). When the call ends for any reason,
 * including "answered on another phone", the video closes with the screen.
 */
@Composable
fun CallScreen(
    call: CallState,
    config: DoorbellConfig,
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

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (call !is CallState.Ended && config.isCameraComplete) {
            RtspVideo(
                url = config.rtspUrl(),
                listen = config.listen && call is CallState.Incoming,
                onStatus = {},
                modifier = Modifier.fillMaxSize(),
            )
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
        Text(
            title,
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(24.dp)
                .background(Color.Black.copy(alpha = 0.5f), MaterialTheme.shapes.small)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )

        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(32.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (call) {
                is CallState.Incoming -> Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    RoundButton(stringResource(R.string.decline), Red, onHangUp)
                    RoundButton(stringResource(R.string.answer), Green, onAnswer)
                }

                is CallState.Active -> {
                    Button(
                        onClick = onOpenDoor,
                        enabled = config.dtmfCode.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Brand.Yellow, contentColor = Brand.Night),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.open_door), style = MaterialTheme.typography.titleMedium) }
                    RoundButton(stringResource(R.string.hang_up), Red, onHangUp)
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

@Composable
private fun RoundButton(label: String, color: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
        modifier = Modifier.size(96.dp),
    ) { Text(label) }
}
