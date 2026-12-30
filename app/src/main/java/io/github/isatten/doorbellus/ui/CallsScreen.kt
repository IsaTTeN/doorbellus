package io.github.isatten.doorbellus.ui

import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.history.CallResult
import io.github.isatten.doorbellus.history.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The call history: every doorbell call, newest first, with the caller's photo when
 * there is one. A tap shows the call larger, with Keep and Delete. Kept calls show a
 * pin and stay through every cleanup. A call's doorbell can be called back from there.
 */
@Composable
fun CallsScreen(
    records: List<CallRecord>,
    photoFile: (String) -> File,
    onPlay: (CallRecord) -> Unit,
    onShare: (CallRecord) -> Unit,
    onDelete: (id: Long) -> Unit,
    onPin: (id: Long, pinned: Boolean) -> Unit,
    onClear: () -> Unit,
    /** Whether the doorbell of a call can be called back (see DoorbellConfig.canCall). */
    canCall: (CallRecord) -> Boolean = { false },
    /** Calls back the doorbell of a call. */
    onCall: (CallRecord) -> Unit = {},
    /** A call to open at once, e.g. from its missed-call notification; null if none. */
    openFirst: Long? = null,
    /** [openFirst] is open. */
    onOpened: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // By id: the dialog follows the record as it changes (kept or not).
    var openId by remember { mutableStateOf<Long?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDeletePinned by remember { mutableStateOf<Long?>(null) }
    // Opened once its record is loaded: the history reads its file after the screen shows.
    LaunchedEffect(openFirst, records.any { it.id == openFirst }) {
        if (openFirst != null && records.any { it.id == openFirst }) {
            openId = openFirst
            onOpened()
        }
    }

    Column(modifier.fillMaxSize().padding(start = 24.dp, top = 8.dp, end = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { ScreenHeader(stringResource(R.string.calls), onBack) }
            if (records.isNotEmpty()) {
                TextButton(onClick = {
                    confirmClear = true
                }) { Text(stringResource(R.string.delete_all)) }
            }
        }
        if (records.isEmpty()) {
            Help(stringResource(R.string.no_calls), Modifier.padding(top = 24.dp))
        }
        val listState = rememberLazyListState()
        // The list keeps its place by key, so a new call would land just above the
        // screen. When the list was at the top, show the new call. Not on the first load,
        // nor when the newest call is deleted, nor when the user had scrolled down.
        val shownNewest = remember { mutableStateOf<Long?>(null) }
        SideEffect {
            val before = shownNewest.value
            val newest = records.firstOrNull()?.id
            if (before != null && newest != before && !listState.canScrollBackward &&
                records.drop(1).any { it.id == before }
            ) {
                listState.requestScrollToItem(0)
            }
            shownNewest.value = newest
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(records, key = { it.id }) { record ->
                CallRow(record, photoFile) { openId = record.id }
                HorizontalDivider()
            }
        }
    }

    records.firstOrNull { it.id == openId }?.let { record ->
        AlertDialog(
            onDismissRequest = { openId = null },
            title = { Text(record.doorbellName) },
            text = {
                // Scrolls: with large text the buttons must stay reachable.
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    record.photo?.let { name ->
                        Photo(
                            photoFile(name),
                            sample = 1,
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9),
                        )
                    }
                    Text(callSummary(record))
                    // In order of use: call back, the recording, then Keep with its help.
                    // Back to whoever was at the door: our own call to that doorbell.
                    if (canCall(record)) {
                        Button(onClick = {
                            openId = null
                            onCall(record)
                        }) {
                            Icon(painterResource(R.drawable.ic_call), contentDescription = null)
                            Text(
                                stringResource(R.string.call_again),
                                Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                    if (record.recording != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { onPlay(record) }) {
                                Icon(
                                    painterResource(
                                        if (record.recordingVideo) {
                                            R.drawable.ic_videocam
                                        } else {
                                            R.drawable.ic_mic
                                        },
                                    ),
                                    contentDescription = null,
                                )
                                Text(
                                    stringResource(R.string.play_recording),
                                    Modifier.padding(start = 8.dp),
                                )
                            }
                            IconButton(onClick = {
                                onShare(record)
                            }, modifier = Modifier.padding(start = 8.dp)) {
                                Icon(
                                    painterResource(R.drawable.ic_share),
                                    contentDescription = stringResource(R.string.share_recording),
                                )
                            }
                        }
                    }
                    // Keep: through the history's and the recordings' cleanups, and Delete all.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val keepLabel = stringResource(R.string.keep)
                        val togglePin = { onPin(record.id, !record.pinned) }
                        OutlinedButton(
                            onClick = togglePin,
                            // TalkBack: one switch, "Keep, on/off", not a label that changes.
                            modifier = Modifier.clearAndSetSemantics {
                                contentDescription = keepLabel
                                role = Role.Switch
                                toggleableState = ToggleableState(record.pinned)
                                onClick {
                                    togglePin()
                                    true
                                }
                            },
                        ) {
                            Icon(
                                painterResource(
                                    if (record.pinned) {
                                        R.drawable.ic_push_pin
                                    } else {
                                        R.drawable.ic_push_pin_outline
                                    },
                                ),
                                contentDescription = null,
                            )
                            Text(
                                stringResource(if (record.pinned) R.string.kept else R.string.keep),
                                Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                    Help(
                        stringResource(
                            if (record.pinned) R.string.kept_help else R.string.keep_help,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { openId = null }) { Text(stringResource(R.string.close)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    openId = null
                    if (record.pinned) confirmDeletePinned = record.id else onDelete(record.id)
                }) { Text(stringResource(R.string.delete)) }
            },
        )
    }

    // A kept call goes only when the user says so twice.
    confirmDeletePinned?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmDeletePinned = null },
            text = { Text(stringResource(R.string.delete_kept_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeletePinned = null
                    onDelete(id)
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmDeletePinned = null
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            text = {
                val kept = records.count { it.pinned }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.delete_all_calls_confirm))
                    if (kept > 0) Text(pluralStringResource(R.plurals.delete_all_keeps, kept, kept))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClear()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmClear = false
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun CallRow(record: CallRecord, photoFile: (String) -> File, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val thumb = Modifier.size(width = 88.dp, height = 50.dp).clip(RoundedCornerShape(6.dp))
        val photo = record.photo
        if (photo != null) {
            Photo(photoFile(photo), sample = 4, modifier = thumb)
        } else {
            Box(
                thumb.background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_videocam),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(record.doorbellName, style = MaterialTheme.typography.titleSmall)
            Text(
                callSummary(record),
                style = MaterialTheme.typography.bodySmall,
                color = resultColor(record.result),
            )
        }
        if (record.pinned) {
            Icon(
                painterResource(R.drawable.ic_push_pin),
                contentDescription = stringResource(R.string.kept),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 8.dp).size(20.dp),
            )
        }
        if (record.recording != null) {
            Icon(
                painterResource(
                    if (record.recordingVideo) R.drawable.ic_videocam else R.drawable.ic_mic,
                ),
                contentDescription = stringResource(R.string.recorded),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * "Missed · 8 Dec, 18:42", "Answered · 1:05 · 8 Dec, 18:42", or "Transferred to Mom · 0:40 ·
 * 8 Dec, 18:42".
 */
@Composable
private fun callSummary(record: CallRecord): String {
    val context = LocalContext.current
    val transferred = record.transferredTo
    val result = if (transferred != null) {
        stringResource(R.string.result_transferred, transferred)
    } else {
        stringResource(
            when (record.result) {
                CallResult.ANSWERED ->
                    if (record.outgoing) R.string.result_called else R.string.result_answered
                CallResult.NOT_CONNECTED -> R.string.result_not_connected
                CallResult.ANSWERED_ELSEWHERE -> R.string.result_answered_elsewhere
                CallResult.MISSED -> R.string.result_missed
                CallResult.DECLINED -> R.string.result_declined
                CallResult.ONGOING -> R.string.result_ongoing
            },
        )
    }
    val time = DateUtils.formatDateTime(
        context,
        record.startedAt,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )
    return listOfNotNull(result, record.talkMs?.let(::formatDuration), time).joinToString(" · ")
}

@Composable
private fun resultColor(result: CallResult) = when (result) {
    CallResult.MISSED -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** A stored photo, decoded off the main thread; [sample] > 1 for thumbnails. */
@Composable
private fun Photo(file: File, sample: Int, modifier: Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, file, sample) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(
                file.path,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )?.asImageBitmap()
        }
    }
    val image = bitmap
    if (image != null) {
        Image(
            image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    }
}
