package io.github.isatten.doorbellus.ui

import android.view.Surface
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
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
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.home.DoorState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.zIndex
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.sip.callId
import io.github.isatten.doorbellus.ui.theme.Brand
import io.github.isatten.doorbellus.sip.VideoSize
import io.github.isatten.doorbellus.video.CAMERA_ASPECT
import io.github.isatten.doorbellus.video.RtspVideo
import io.github.isatten.doorbellus.video.SipVideo
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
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
    /** The door's sensor, once answered; null when the doorbell has none. */
    doorState: DoorState?,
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

    val name = doorbell?.name?.trim()?.ifEmpty { null }
    val title = when (call) {
        is CallState.Incoming -> stringResource(R.string.ringing, name ?: call.from)
        is CallState.Active -> stringResource(R.string.in_call, name ?: call.from)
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

        if (call is CallState.Active && doorState != null) {
            DoorIndicator(doorState, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp))
        }

        // The indoor camera (once answered) sits small over the outside one; a tap swaps
        // them. Both keep their place in the tree, only their size changes, so neither
        // video restarts on a swap.
        val indoorUrl = if (call is CallState.Active) doorbell?.indoorRtspUrl() else null
        var indoorLarge by remember(call.callId) { mutableStateOf(false) }
        val outsideSmall = indoorUrl != null && indoorLarge
        val smallSlot = Modifier
            .padding(12.dp)
            .fillMaxWidth(SMALL_VIDEO_WIDTH)
            .aspectRatio(CAMERA_ASPECT)
            .zIndex(1f)
            .border(1.dp, Color.White.copy(alpha = 0.7f))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Box(
                if (outsideSmall) smallSlot.align(Alignment.TopEnd) else Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                // After answering, video comes by SIP with the audio (lip sync). Its view sits
                // under the RTSP one, which keeps playing until the first SIP picture is drawn.
                if (call is CallState.Active) {
                    val ratio = sipVideoSize?.let { it.width.toFloat() / it.height } ?: CAMERA_ASPECT
                    SipVideo(
                        onSurface = onVideoSurface,
                        onFirstFrame = onVideoRendered,
                        modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                    )
                }
                val sipVideoShown = call is CallState.Active && sipVideoSize != null
                if (call !is CallState.Ended && doorbell != null && doorbell.isCameraComplete && !sipVideoShown) {
                    RtspVideo(
                        url = doorbell.rtspUrl(),
                        listen = doorbell.listen && call is CallState.Incoming,
                        onStatus = {},
                        modifier = Modifier.fillMaxWidth().aspectRatio(CAMERA_ASPECT),
                    )
                }
            }
            if (indoorUrl != null) {
                Box(
                    if (outsideSmall) Modifier.fillMaxSize() else smallSlot.align(Alignment.TopEnd),
                    contentAlignment = Alignment.Center,
                ) {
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
                is CallState.Active -> DoorControls(
                    callId = call.id,
                    hasCode = doorbell?.dtmfCode?.isNotBlank() == true,
                    onHangUp = onHangUp,
                    onOpenDoor = onOpenDoor,
                )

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

/** Share of the video area's width taken by the small camera. */
private const val SMALL_VIDEO_WIDTH = 0.38f

/** "Door open" / "Door closed" from the Home Assistant sensor, announced when it changes. */
@Composable
private fun DoorIndicator(state: DoorState, modifier: Modifier = Modifier) {
    val (text, color) = when (state) {
        DoorState.OPEN -> stringResource(R.string.door_open) to Color(0xFFEF6C00)
        DoorState.CLOSED -> stringResource(R.string.door_closed) to Green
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

/**
 * Hang up and "Open door" (#32), plus a line above them for "Hold to open the door" and
 * "Door opened". The door button has to be held for [DOOR_HOLD_MS] while a ring fills up
 * around it: a tap by mistake must never open the front door.
 */
@Composable
private fun DoorControls(callId: Long, hasCode: Boolean, onHangUp: () -> Unit, onOpenDoor: () -> Unit) {
    val answeredAt = remember(callId) { SystemClock.elapsedRealtime() }
    var sentAt by remember(callId) { mutableStateOf<Long?>(null) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val phase = doorButtonPhase(hasCode, now - answeredAt, sentAt?.let { now - it })
    // The phase depends on time only while guarding or resting: tick until it settles.
    LaunchedEffect(phase) {
        while (phase == DoorButtonPhase.ANSWER_GUARD || phase == DoorButtonPhase.SENT) {
            delay(100)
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
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        // Same places as while ringing, so nothing moves: hang up where "decline" was,
        // open the door where "answer" was.
        RoundButton(stringResource(R.string.hang_up), R.drawable.ic_call_end, Red, onHangUp)
        HoldToOpenButton(
            phase = phase,
            onHint = { hintShown = false; hints++ },
            onOpen = {
                val t = SystemClock.elapsedRealtime()
                hintShown = false
                sentAt = t
                now = t
                onOpenDoor()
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
                if (ready) drawArc(Color.White.copy(alpha = 0.25f), 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
                drawArc(
                    Brand.Yellow, -90f, 360f * progress.value, false, topLeft, arcSize,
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
                            onLongClick(label) { onOpen(); true }
                            onClick { onHint(); true }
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
                            haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            val hold = scope.launch {
                                progress.snapTo(0f)
                                progress.animateTo(1f, tween(DOOR_HOLD_MS.toInt(), easing = LinearEasing))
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
                    Icon(painterResource(R.drawable.ic_lock_open), contentDescription = null, modifier = Modifier.size(32.dp))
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
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = contentColor),
                modifier = Modifier.size(72.dp),
            ) { Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(32.dp)) }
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
