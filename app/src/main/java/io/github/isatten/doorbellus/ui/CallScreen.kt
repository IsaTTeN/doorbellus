package io.github.isatten.doorbellus.ui

import android.view.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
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
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.sip.TransferFailure
import io.github.isatten.doorbellus.video.RtspStatus
import io.github.isatten.doorbellus.video.RtspVideo
import io.github.isatten.doorbellus.video.SipVideo
import io.github.isatten.doorbellus.video.StreamFormats
import io.github.isatten.doorbellus.video.VideoInfo
import io.github.isatten.doorbellus.video.VideoSource
import io.github.isatten.doorbellus.video.rememberAspect
import io.github.isatten.doorbellus.video.sipAspect

/**
 * Incoming, outgoing or active doorbell call, hybrid video: RTSP while ringing or calling (the
 * door station sends no SIP video before 200 OK), SIP video once answered, in sync with the audio.
 * When the call ends for any reason, including "answered on another phone", the video
 * closes with the screen.
 */
@Composable
internal fun CallScreen(
    ui: CallUi,
    actions: CallActions,
    onVideoSurface: (surface: Surface?, onFirstFrame: () -> Unit, onDetached: () -> Unit) -> Unit,
    /** No microphone permission: the visitor won't hear the user, so the screen says so. */
    micMissing: Boolean = false,
) {
    val call = ui.call
    val doorbell = ui.doorbell
    val sipVideoSize = ui.sipVideoSize
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val name = doorbell?.name?.trim()?.ifEmpty { null }
    val title = when (call) {
        is CallState.Incoming -> stringResource(R.string.ringing, name ?: call.from)
        is CallState.Outgoing -> stringResource(R.string.calling, name ?: call.to)
        is CallState.Active -> stringResource(R.string.in_call, name ?: call.from)
        is CallState.Ended -> when (call.reason) {
            EndReason.ANSWERED_ELSEWHERE -> stringResource(R.string.answered_elsewhere)
            EndReason.MISSED -> stringResource(R.string.missed)
            EndReason.HUNG_UP, EndReason.DECLINED -> stringResource(R.string.call_ended)
            EndReason.TRANSFERRED -> stringResource(R.string.transferred_to, call.transferredTo)
            EndReason.CANCELLED -> stringResource(R.string.call_cancelled)
            EndReason.BUSY -> stringResource(R.string.call_busy)
            EndReason.NO_ANSWER -> stringResource(R.string.call_no_answer)
            EndReason.UNREACHABLE -> stringResource(R.string.call_unreachable)
        }
        CallState.Idle -> ""
    }

    // For the video details line.
    var rtspStatus by remember { mutableStateOf<RtspStatus>(RtspStatus.Connecting) }

    val messages: @Composable ColumnScope.() -> Unit = {
        Text(
            title,
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(16.dp),
        )

        // Answering still shows and plays the door; only the way back is missing.
        if (micMissing && call !is CallState.Ended && call != CallState.Idle) {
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
        val transfer = ui.transfer
        val failure = transfer?.failure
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

        if (call is CallState.Active && ui.doorState != null) {
            DoorIndicator(
                ui.doorState,
                Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
            )
        }
    }

    val video: @Composable (Modifier) -> Unit = { modifier ->
        // The indoor camera, once answered, under the doorbell's video.
        // Right under the video, small (Settings, Video details): what it is.
        val sipMs = ui.sipFirstImageMs
        val rtsp = rtspStatus
        val info = when {
            !ui.showVideoInfo || call is CallState.Ended -> null
            call is CallState.Active && sipVideoSize != null && sipMs != null ->
                VideoInfo(VideoSource.SIP, "H.264", sipVideoSize.width, sipVideoSize.height, sipMs)
            rtsp is RtspStatus.Playing -> rtsp.toInfo()
            else -> null
        }
        WithIndoorCamera(
            indoorUrl = if (call is CallState.Active) doorbell?.indoorRtspUrl() else null,
            modifier = modifier,
            below = { if (info != null) VideoBadge { VideoInfoText(info) } },
        ) {
            // After answering, video comes by SIP with the audio (lip sync). Its view sits
            // under the RTSP one, which keeps playing until the first SIP picture is drawn.
            if (call is CallState.Active) {
                val known by StreamFormats.known.collectAsState()
                val ratio = sipAspect(
                    doorbell,
                    known,
                    sipVideoSize?.width ?: 0,
                    sipVideoSize?.height ?: 0,
                )
                SipVideo(
                    onSurface = onVideoSurface,
                    onFirstFrame = { actions.videoRendered(call.id) },
                    modifier = Modifier.aspectRatio(ratio),
                )
            }
            val sipVideoShown = call is CallState.Active && sipVideoSize != null
            // Also once ended while Call again is offered: is whoever rang still there?
            val ended = call is CallState.Ended && !ui.callAgain
            if (!ended && doorbell != null && doorbell.isCameraComplete && !sipVideoShown) {
                RtspVideo(
                    url = doorbell.rtspUrl(),
                    listen = doorbell.listen && call is CallState.Incoming,
                    onStatus = { rtspStatus = it },
                    modifier = Modifier.aspectRatio(rememberAspect(doorbell)),
                )
            }
        }
    }

    val buttons: @Composable () -> Unit = {
        Column(
            Modifier.padding(24.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CallButtons(ui, actions)
        }
    }

    // Nothing covers the picture (the camera's clock sits on its edges), nor the picture
    // anything else: title, video and buttons one under another or, on a wide screen (the
    // phone in landscape), the video with the rest beside it.
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        if (maxWidth > maxHeight && maxWidth >= SIDE_PANEL_WIDTH + MIN_SIDE_VIDEO_WIDTH) {
            Row(Modifier.fillMaxSize()) {
                video(Modifier.weight(1f).fillMaxHeight())
                // On a very short screen it scrolls, and starts at the buttons.
                Column(
                    Modifier
                        .width(SIDE_PANEL_WIDTH)
                        .verticalScroll(rememberScrollState(), reverseScrolling = true)
                        .heightIn(min = this@BoxWithConstraints.maxHeight),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.fillMaxWidth(), content = messages)
                    buttons()
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                messages()
                video(Modifier.weight(1f).fillMaxWidth())
                buttons()
            }
        }
    }
}

/** In landscape, the title and the buttons beside the video: room for three audio buttons. */
private val SIDE_PANEL_WIDTH = 320.dp

/** With less width than this left for the video, all goes one under another. */
private val MIN_SIDE_VIDEO_WIDTH = 200.dp
