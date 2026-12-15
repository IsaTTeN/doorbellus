package io.github.isatten.doorbellus.ui

import android.os.SystemClock
import android.view.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.HouseExtension
import io.github.isatten.doorbellus.home.DoorState
import io.github.isatten.doorbellus.sip.CallAudio
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.sip.Transfer
import io.github.isatten.doorbellus.sip.TransferFailure
import io.github.isatten.doorbellus.sip.VideoSize
import io.github.isatten.doorbellus.video.CAMERA_ASPECT
import io.github.isatten.doorbellus.video.RtspStatus
import io.github.isatten.doorbellus.video.RtspVideo
import io.github.isatten.doorbellus.video.SipVideo
import io.github.isatten.doorbellus.video.VideoInfo
import io.github.isatten.doorbellus.video.VideoSource
import kotlinx.coroutines.delay

/**
 * Incoming / active doorbell call, hybrid video: RTSP while ringing (the door station
 * sends no SIP video before 200 OK), SIP video after answering, in sync with the audio.
 * When the call ends for any reason, including "answered on another phone", the video
 * closes with the screen.
 */
@Composable
fun CallScreen(
    call: CallState,
    /** The calling doorbell; null for an unknown caller: no preview, no door button. */
    doorbell: Doorbell?,
    sipVideoSize: VideoSize?,
    /** Show the small line under the video with its source, format, size and first image time (Settings). */
    showVideoInfo: Boolean,
    /** The door's sensor, once answered; null when the doorbell has none. */
    doorState: DoorState?,
    onVideoSurface: (Surface?, () -> Unit) -> Unit,
    onVideoRendered: () -> Unit,
    onAnswer: () -> Unit,
    onHangUp: () -> Unit,
    onOpenDoor: () -> Unit,
    onEndedShown: () -> Unit,
    /** The answered call's loudspeaker and microphone. */
    audio: CallAudio = CallAudio(),
    onSpeaker: (Boolean) -> Unit = {},
    onMute: (Boolean) -> Unit = {},
    /** No microphone permission: the visitor won't hear the user, so the screen says so. */
    micMissing: Boolean = false,
    /** The transfer going on, or one that just failed; the extensions Transfer offers. */
    transfer: Transfer? = null,
    transferTargets: List<HouseExtension> = emptyList(),
    onTransfer: (HouseExtension) -> Unit = {},
    onCompleteTransfer: () -> Unit = {},
    onCancelTransfer: () -> Unit = {},
) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val name = doorbell?.name?.trim()?.ifEmpty { null }
    val title = when (call) {
        is CallState.Incoming -> stringResource(R.string.ringing, name ?: call.from)
        is CallState.Active -> stringResource(R.string.in_call, name ?: call.from)
        is CallState.Ended -> when (call.reason) {
            EndReason.ANSWERED_ELSEWHERE -> stringResource(R.string.answered_elsewhere)
            EndReason.MISSED -> stringResource(R.string.missed)
            EndReason.HUNG_UP, EndReason.DECLINED -> stringResource(R.string.call_ended)
            EndReason.TRANSFERRED -> stringResource(R.string.transferred_to, call.transferredTo)
        }
        CallState.Idle -> ""
    }

    // For the video details line: the RTSP picture's, and how long the SIP one took after answering.
    var rtspStatus by remember { mutableStateOf<RtspStatus>(RtspStatus.Connecting) }
    val answeredAt = remember(call is CallState.Active) { SystemClock.elapsedRealtime() }
    var sipFirstImageMs by remember(call is CallState.Active) { mutableStateOf<Long?>(null) }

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

        // Answering still shows and plays the door; only the way back is missing.
        if (micMissing && (call is CallState.Incoming || call is CallState.Active)) {
            Text(
                stringResource(R.string.call_no_microphone),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
        }

        // A transfer that did not go through: the door is back, and why.
        val failure = transfer?.takeIf { call is CallState.Active && it.callId == call.id }?.failure
        if (failure != null) {
            Text(
                when (failure) {
                    TransferFailure.NO_ANSWER ->
                        stringResource(R.string.transfer_no_answer, transfer.name)
                    TransferFailure.HUNG_UP -> stringResource(
                        R.string.transfer_hung_up,
                        transfer.name,
                    )
                    TransferFailure.REFUSED -> stringResource(R.string.transfer_refused)
                },
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        if (call is CallState.Active && doorState != null) {
            DoorIndicator(
                doorState,
                Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
            )
        }

        // The indoor camera, once answered, under the doorbell's video.
        // Right under the video, small (Settings, Video details): what it is.
        val sipMs = sipFirstImageMs
        val rtsp = rtspStatus
        val info = when {
            !showVideoInfo || call is CallState.Ended -> null
            call is CallState.Active && sipVideoSize != null && sipMs != null ->
                VideoInfo(VideoSource.SIP, "H.264", sipVideoSize.width, sipVideoSize.height, sipMs)
            rtsp is RtspStatus.Playing -> rtsp.toInfo()
            else -> null
        }
        WithIndoorCamera(
            indoorUrl = if (call is CallState.Active) doorbell?.indoorRtspUrl() else null,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            below = { if (info != null) VideoBadge { VideoInfoText(info) } },
        ) {
            // After answering, video comes by SIP with the audio (lip sync). Its view sits
            // under the RTSP one, which keeps playing until the first SIP picture is drawn.
            if (call is CallState.Active) {
                val ratio = sipVideoSize?.let { it.width.toFloat() / it.height } ?: CAMERA_ASPECT
                SipVideo(
                    onSurface = onVideoSurface,
                    onFirstFrame = {
                        if (sipFirstImageMs == null) {
                            sipFirstImageMs = SystemClock.elapsedRealtime() - answeredAt
                        }
                        onVideoRendered()
                    },
                    modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                )
            }
            val sipVideoShown = call is CallState.Active && sipVideoSize != null
            if (call !is CallState.Ended && doorbell != null && doorbell.isCameraComplete &&
                !sipVideoShown
            ) {
                RtspVideo(
                    url = doorbell.rtspUrl(),
                    listen = doorbell.listen && call is CallState.Incoming,
                    onStatus = { rtspStatus = it },
                    modifier = Modifier.fillMaxWidth().aspectRatio(CAMERA_ASPECT),
                )
            }
        }

        Column(
            Modifier.navigationBarsPadding().padding(24.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CallButtons(
                call,
                doorbell,
                audio,
                onAnswer,
                onHangUp,
                onOpenDoor,
                onSpeaker,
                onMute,
                transfer,
                transferTargets,
                onTransfer,
                onCompleteTransfer,
                onCancelTransfer,
            )
        }
    }

    if (call is CallState.Ended) {
        LaunchedEffect(call) {
            delay(ENDED_SHOWN_MS)
            onEndedShown()
        }
    }
}

/** How long the screen shows that the call ended before it closes. */
private const val ENDED_SHOWN_MS = 2_000L
