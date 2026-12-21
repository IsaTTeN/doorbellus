package io.github.isatten.doorbellus.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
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
import io.github.isatten.doorbellus.data.HouseExtension
import io.github.isatten.doorbellus.sip.AudioOutput
import io.github.isatten.doorbellus.sip.CallAudio
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.Transfer
import io.github.isatten.doorbellus.sip.TransferStep
import io.github.isatten.doorbellus.sip.microphoneOff
import io.github.isatten.doorbellus.sip.speaker
import io.github.isatten.doorbellus.ui.theme.Brand
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Answer, and Call on the live view. */
internal val Green = Color(0xFF2E7D32)
private val Red = Color(0xFFC62828)
private val Grey = Color(0xFF616161)

/** A 72 dp round button plus 8 dp around it for the door button's ring. */
private val BUTTON_SLOT = 88.dp

/**
 * The call's buttons: answer and decline while ringing; Cancel while we call the doorbell;
 * once answered, hang up and the door, with the loudspeaker and microphone above them, and
 * Transfer between those when there are extensions to transfer to. While a transfer goes on,
 * Cancel and Complete take the place of hang up and the door. Once the call has ended, Close
 * and Call again while the screen offers it ([CallUi.callAgain]).
 */
@Composable
internal fun CallButtons(ui: CallUi, actions: CallActions) {
    when (val call = ui.call) {
        is CallState.Incoming -> TwoSlots(
            {
                RoundButton(
                    stringResource(R.string.decline),
                    R.drawable.ic_call_end,
                    Red,
                    { actions.hangUp(call.id) },
                )
            },
            {
                RoundButton(
                    stringResource(R.string.answer),
                    R.drawable.ic_call,
                    Green,
                    { actions.answer(call.id) },
                )
            },
        )

        // Calling the doorbell: Cancel where hang up will be once it answers.
        is CallState.Outgoing -> TwoSlots(
            {
                RoundButton(
                    stringResource(R.string.cancel),
                    R.drawable.ic_call_end,
                    Red,
                    { actions.hangUp(call.id) },
                )
            },
            {},
        )

        is CallState.Active -> {
            val audioControls = @Composable { middle: @Composable () -> Unit ->
                if (ui.audio != null) {
                    AudioControls(
                        ui.audio,
                        onSpeaker = { actions.setSpeaker(call.id, it) },
                        onMute = { actions.mute(call.id, it) },
                        middle = middle,
                    )
                }
            }
            if (ui.transfer != null && ui.transferring) {
                TransferControls(
                    ui.transfer,
                    onCancel = { actions.cancelTransfer(call.id) },
                    onComplete = { actions.completeTransfer(call.id) },
                ) { audioControls {} }
            } else {
                // Same places as while ringing, so nothing moves: hang up where "decline"
                // was, open the door where "answer" was.
                DoorControls(
                    phase = ui.doorButton,
                    onHangUp = { actions.hangUp(call.id) },
                    onOpenDoor = { actions.openDoor(call.id) },
                ) {
                    audioControls {
                        if (ui.transferTargets.isNotEmpty()) {
                            TransferButton(ui.transferTargets) { actions.transfer(call.id, it) }
                        }
                    }
                }
            }
        }

        // Ended: Close and Call again while the screen offers it; nothing otherwise.
        is CallState.Ended -> if (ui.callAgain) {
            TwoSlots(
                {
                    RoundButton(
                        stringResource(R.string.close),
                        R.drawable.ic_close,
                        Grey,
                        actions::close,
                    )
                },
                {
                    RoundButton(
                        stringResource(R.string.call_again),
                        R.drawable.ic_call,
                        Green,
                        actions::callAgain,
                    )
                },
            )
        }

        CallState.Idle -> Unit
    }
}

/**
 * Hang up and "Open door", with [audioControls] right above them and, above
 * those, a line for "Hold to open the door" and "Door opened". The door button has to be
 * held for [DOOR_HOLD_MS] while a ring fills up around it: a tap by mistake must never open
 * the front door.
 */
@Composable
private fun DoorControls(
    phase: DoorButtonPhase,
    onHangUp: () -> Unit,
    onOpenDoor: () -> Unit,
    audioControls: @Composable () -> Unit,
) {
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
                        hintShown = false
                        onOpenDoor()
                    },
                )
            },
        )
    }
}

/**
 * Transfer: picks the house extension to pass the door to, from a list (never a typed
 * number), so a tap by mistake does nothing yet.
 */
@Composable
private fun TransferButton(targets: List<HouseExtension>, onTransfer: (HouseExtension) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    SmallButton(stringResource(R.string.transfer), R.drawable.ic_phone_forwarded) {
        picking = true
    }
    if (!picking) return
    AlertDialog(
        onDismissRequest = { picking = false },
        title = { Text(stringResource(R.string.transfer_to)) },
        text = {
            Column {
                targets.forEach { target ->
                    TextButton(
                        onClick = {
                            picking = false
                            onTransfer(target)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(R.string.extension_label, target.name, target.number),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * While the door waits on hold: what the transfer is doing, the loudspeaker and microphone
 * (now for the extension), then Cancel, back to the door, where hang up was, and Complete,
 * once the extension answered, where the door button was.
 */
@Composable
private fun TransferControls(
    transfer: Transfer,
    onCancel: () -> Unit,
    onComplete: () -> Unit,
    audioControls: @Composable () -> Unit,
) {
    Text(
        when (transfer.step) {
            TransferStep.CALLING ->
                stringResource(R.string.transfer_calling, transfer.name, transfer.number)
            TransferStep.TALKING -> stringResource(R.string.transfer_talking, transfer.name)
            else -> stringResource(R.string.transfer_completing, transfer.name)
        },
        color = Color.White,
        maxLines = 2,
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    val completing = transfer.step == TransferStep.COMPLETING
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        audioControls()
        TwoSlots(
            {
                RoundButton(
                    stringResource(R.string.cancel),
                    R.drawable.ic_call_end,
                    Red,
                    onCancel,
                    enabled = !completing,
                )
            },
            {
                RoundButton(
                    stringResource(R.string.transfer_complete),
                    R.drawable.ic_phone_forwarded,
                    Green,
                    onComplete,
                    enabled = transfer.step == TransferStep.TALKING,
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
                                // Timed by the frames, not by an animation: with animations
                                // off in Android, that one ends at once.
                                val start = withFrameMillis { it }
                                var heldMs = 0L
                                while (heldMs < DOOR_HOLD_MS) {
                                    progress.snapTo(heldMs.toFloat() / DOOR_HOLD_MS)
                                    heldMs = withFrameMillis { it } - start
                                }
                                progress.snapTo(1f)
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                onOpen()
                            }
                            val early = try {
                                waitForUpOrCancellation()
                                hold.isActive
                            } finally {
                                hold.cancel() // also when the gesture itself is cut short
                            }
                            if (early) {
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
 * Loudspeaker and microphone. The loudspeaker button lights up while on; off, it shows
 * where the sound goes instead (phone, headphones, Bluetooth). With nowhere else to go (a
 * tablet without an earpiece) it stays on and cannot be pressed. The mute button turns red
 * while our voice is not sent.
 */
@Composable
private fun AudioControls(
    audio: CallAudio,
    onSpeaker: (Boolean) -> Unit,
    onMute: (Boolean) -> Unit,
    /** A button between them, e.g. Transfer. */
    middle: @Composable () -> Unit = {},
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
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        AudioPair(audio, personal, speaker, onSpeaker, onMute)
        middle()
    }
}

@Composable
private fun AudioPair(
    audio: CallAudio,
    personal: Pair<Int, String>,
    speaker: String,
    onSpeaker: (Boolean) -> Unit,
    onMute: (Boolean) -> Unit,
) {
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

/** A smaller round button with its label underneath, the size of the audio buttons. */
@Composable
private fun SmallButton(label: String, @DrawableRes icon: Int, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = Color.White.copy(alpha = 0.18f),
                contentColor = Color.White,
            ),
            modifier = Modifier.size(56.dp),
        ) {
            Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(26.dp))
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
internal fun RoundButton(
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
