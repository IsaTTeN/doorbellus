package io.github.isatten.doorbellus.ui

import android.os.SystemClock
import android.view.Surface
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.home.DoorState
import io.github.isatten.doorbellus.sip.AudioOutput
import io.github.isatten.doorbellus.sip.CallAudio
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.sip.VideoSize
import io.github.isatten.doorbellus.sip.callId
import io.github.isatten.doorbellus.sip.microphoneOff
import io.github.isatten.doorbellus.sip.speaker
import io.github.isatten.doorbellus.ui.theme.Brand
import io.github.isatten.doorbellus.video.CAMERA_ASPECT
import io.github.isatten.doorbellus.video.RtspStatus
import io.github.isatten.doorbellus.video.RtspVideo
import io.github.isatten.doorbellus.video.SipVideo
import io.github.isatten.doorbellus.video.VideoInfo
import io.github.isatten.doorbellus.video.VideoSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Green = Color(0xFF2E7D32)
private val Red = Color(0xFFC62828)

/** A 72 dp round button plus 8 dp around it for the door button's ring. */
private val BUTTON_SLOT = 88.dp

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
    /** The answered call's loudspeaker and microphone (#91). */
    audio: CallAudio = CallAudio(),
    onSpeaker: (Boolean) -> Unit = {},
    onMute: (Boolean) -> Unit = {},
    /** No microphone permission: the visitor won't hear the user, so the screen says so. */
    micMissing: Boolean = false,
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
            when (call) {
                is CallState.Incoming -> TwoSlots(
                    {
                        RoundButton(
                            stringResource(R.string.decline),
                            R.drawable.ic_call_end,
                            Red,
                            onHangUp,
                        )
                    },
                    {
                        RoundButton(
                            stringResource(R.string.answer),
                            R.drawable.ic_call,
                            Green,
                            onAnswer,
                        )
                    },
                )

                // Same places as while ringing, so nothing moves: hang up where "decline"
                // was, open the door where "answer" was.
                is CallState.Active -> DoorControls(
                    callId = call.id,
                    hasCode = doorbell?.dtmfCode?.isNotBlank() == true,
                    onHangUp = onHangUp,
                    onOpenDoor = onOpenDoor,
                ) {
                    if (audio.callId == call.id) AudioControls(audio, onSpeaker, onMute)
                }

                else -> Unit
            }
        }
    }

    if (call is CallState.Ended) {
        LaunchedEffect(call) {
            delay(ENDED_SHOWN_MS)
            onEndedShown()
        }
    }
}

/**
 * Hang up and "Open door" (#32), with [audioControls] right above them (#91) and, above
 * those, a line for "Hold to open the door" and "Door opened". The door button has to be
 * held for [DOOR_HOLD_MS] while a ring fills up around it: a tap by mistake must never open
 * the front door.
 */
@Composable
private fun DoorControls(
    callId: Long,
    hasCode: Boolean,
    onHangUp: () -> Unit,
    onOpenDoor: () -> Unit,
    audioControls: @Composable () -> Unit,
) {
    val answeredAt = remember(callId) { SystemClock.elapsedRealtime() }
    var sentAt by remember(callId) { mutableStateOf<Long?>(null) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val phase = doorButtonPhase(hasCode, now - answeredAt, sentAt?.let { now - it })
    // The phase depends on time only while guarding or resting: tick until it settles.
    LaunchedEffect(phase) {
        while (phase == DoorButtonPhase.ANSWER_GUARD || phase == DoorButtonPhase.SENT) {
            delay(DOOR_TICK_MS)
            now = SystemClock.elapsedRealtime()
        }
    }
    var hints by remember { mutableIntStateOf(0) }
    var hintShown by remember { mutableStateOf(false) }
    LaunchedEffect(hints) {
        if (hints == 0) return@LaunchedEffect
        hintShown = true
        delay(DOOR_HINT_MS)
        hintShown = false
    }

    val message = when {
        phase == DoorButtonPhase.SENT -> stringResource(R.string.door_opened)
        hintShown -> stringResource(R.string.hold_to_open)
        else -> ""
    }
    Text(
        message,
        color = Color.White,
        maxLines = 1,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    // The audio buttons sit close above the call buttons, as one group.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        audioControls()
        // Same places as while ringing, so nothing moves: hang up where "decline" was,
        // open the door where "answer" was.
        TwoSlots(
            {
                RoundButton(stringResource(R.string.hang_up), R.drawable.ic_call_end, Red, onHangUp)
            },
            {
                HoldToOpenButton(
                    phase = phase,
                    onHint = {
                        hintShown = false
                        hints++
                    },
                    onOpen = {
                        val t = SystemClock.elapsedRealtime()
                        hintShown = false
                        sentAt = t
                        now = t
                        onOpenDoor()
                    },
                )
            },
        )
    }
}

/** "Open door": hold it while the ring fills up; releasing early cancels and shows the hint. */
@Composable
private fun HoldToOpenButton(phase: DoorButtonPhase, onHint: () -> Unit, onOpen: () -> Unit) {
    val label = stringResource(R.string.open_door)
    val ready = phase == DoorButtonPhase.READY
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(phase) { if (!ready) progress.snapTo(0f) }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(BUTTON_SLOT), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 5.dp.toPx()
                val inset = stroke / 2
                val arcSize = Size(size.width - stroke, size.height - stroke)
                val topLeft = Offset(inset, inset)
                if (ready) {
                    drawArc(
                        Color.White.copy(alpha = 0.25f),
                        0f,
                        360f,
                        false,
                        topLeft,
                        arcSize,
                        style = Stroke(stroke),
                    )
                }
                drawArc(
                    Brand.Yellow,
                    -90f,
                    360f * progress.value,
                    false,
                    topLeft,
                    arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
            Surface(
                shape = CircleShape,
                color = Brand.Yellow,
                contentColor = Brand.Night,
                modifier = Modifier
                    .size(72.dp)
                    .alpha(if (ready) 1f else 0.38f)
                    .clearAndSetSemantics {
                        contentDescription = label
                        role = Role.Button
                        if (ready) {
                            // TalkBack: double tap and hold opens; a double tap only explains.
                            onLongClick(label) {
                                onOpen()
                                true
                            }
                            onClick {
                                onHint()
                                true
                            }
                        } else {
                            disabled()
                        }
                    }
                    .pointerInput(phase) {
                        awaitEachGesture {
                            awaitFirstDown()
                            if (!ready) {
                                waitForUpOrCancellation()
                                return@awaitEachGesture
                            }
                            haptic.performHapticFeedback(
                                HapticFeedbackType.GestureThresholdActivate,
                            )
                            val hold = scope.launch {
                                progress.snapTo(0f)
                                progress.animateTo(
                                    1f,
                                    tween(DOOR_HOLD_MS.toInt(), easing = LinearEasing),
                                )
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                onOpen()
                            }
                            waitForUpOrCancellation()
                            if (hold.isActive) {
                                hold.cancel()
                                onHint()
                                scope.launch { progress.animateTo(0f, tween(200)) }
                            }
                        }
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(R.drawable.ic_lock_open),
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }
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

/**
 * Loudspeaker and microphone (#91). The loudspeaker button lights up while on; off, it shows
 * where the sound goes instead (phone, headphones, Bluetooth). With nowhere else to go (a
 * tablet without an earpiece) it stays on and cannot be pressed. The mute button turns red
 * while our voice is not sent.
 */
@Composable
private fun AudioControls(
    audio: CallAudio,
    onSpeaker: (Boolean) -> Unit,
    onMute: (Boolean) -> Unit,
) {
    val personal = when (audio.personal) {
        AudioOutput.WIRED_HEADSET ->
            R.drawable.ic_headset to stringResource(R.string.output_headphones)
        AudioOutput.BLUETOOTH ->
            R.drawable.ic_bluetooth to stringResource(R.string.output_bluetooth)
        AudioOutput.EARPIECE, AudioOutput.SPEAKER, null ->
            R.drawable.ic_hearing to stringResource(R.string.output_earpiece)
    }
    val speaker = stringResource(R.string.speaker)
    // As in the phone app: mute on the left (over hang up), loudspeaker on the right.
    TwoSlots({
        ToggleButton(
            label = stringResource(R.string.mute),
            description = stringResource(R.string.mute_microphone),
            offState = null,
            icon = if (audio.microphoneOff) R.drawable.ic_mic_off else R.drawable.ic_mic,
            checked = audio.microphoneOff,
            checkedColor = Red,
            checkedContent = Color.White,
            onChange = onMute,
        )
    }) {
        ToggleButton(
            label = if (audio.speaker) speaker else personal.second,
            description = speaker,
            offState = stringResource(R.string.speaker_off_state, personal.second),
            icon = if (audio.speaker) R.drawable.ic_volume_up else personal.first,
            checked = audio.speaker,
            checkedColor = Color.White,
            checkedContent = Brand.Night,
            onChange = onSpeaker,
            enabled = audio.personal != null,
        )
    }
}

/** Two buttons in two equal halves, so each row's buttons line up with the next row's. */
@Composable
private fun TwoSlots(left: @Composable () -> Unit, right: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { left() }
        Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { right() }
    }
}

/**
 * A smaller round on/off button with its label underneath. TalkBack reads [description] and
 * on or off, or [offState] when off if given.
 */
@Composable
private fun ToggleButton(
    label: String,
    description: String,
    offState: String?,
    @DrawableRes icon: Int,
    checked: Boolean,
    checkedColor: Color,
    checkedContent: Color,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconToggleButton(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = IconButtonDefaults.filledIconToggleButtonColors(
                containerColor = Color.White.copy(alpha = 0.18f),
                contentColor = Color.White,
                checkedContainerColor = checkedColor,
                checkedContentColor = checkedContent,
                disabledContainerColor = checkedColor.copy(alpha = 0.6f),
                disabledContentColor = checkedContent,
            ),
            modifier = Modifier
                .size(56.dp)
                .semantics { if (!checked && offState != null) stateDescription = offState },
        ) {
            Icon(
                painterResource(icon),
                contentDescription = description,
                modifier = Modifier.size(26.dp),
            )
        }
        Text(
            label,
            color = Color.White,
            maxLines = 1,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier
                .clearAndSetSemantics {} // the button says it already: one TalkBack stop
                .padding(top = 4.dp)
                .background(Color.Black.copy(alpha = 0.5f), MaterialTheme.shapes.small)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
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
        // Same slot as the door button and its ring, so the buttons line up.
        Box(Modifier.size(BUTTON_SLOT), contentAlignment = Alignment.Center) {
            FilledIconButton(
                onClick = onClick,
                enabled = enabled,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = color,
                    contentColor = contentColor,
                ),
                modifier = Modifier.size(72.dp),
            ) {
                Icon(
                    painterResource(icon),
                    contentDescription = label,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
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

/** How long the screen shows that the call ended before it closes. */
private const val ENDED_SHOWN_MS = 2_000L

/** How often the door button looks at the clock while its phase depends on it. */
private const val DOOR_TICK_MS = 100L
