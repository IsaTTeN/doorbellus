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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.history.CallResult
import io.github.isatten.doorbellus.history.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The call history (#25): every doorbell call, newest first, with the caller's photo when
 * there is one. A tap shows the call larger, with Delete.
 */
@Composable
fun CallsScreen(
    records: List<CallRecord>,
    photoFile: (String) -> File,
    onPlay: (CallRecord) -> Unit,
    onShare: (CallRecord) -> Unit,
    onDelete: (id: Long) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf<CallRecord?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize().padding(start = 24.dp, top = 8.dp, end = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { ScreenHeader(stringResource(R.string.calls), onBack) }
            if (records.isNotEmpty()) {
                TextButton(onClick = { confirmClear = true }) { Text(stringResource(R.string.delete_all)) }
            }
        }
        if (records.isEmpty()) {
            Help(stringResource(R.string.no_calls), Modifier.padding(top = 24.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(records, key = { it.id }) { record ->
                CallRow(record, photoFile) { open = record }
                HorizontalDivider()
            }
        }
    }

    open?.let { record ->
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(record.doorbellName) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    record.photo?.let { name ->
                        Photo(photoFile(name), sample = 1, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9))
                    }
                    Text(callSummary(record))
                    if (record.recording != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { onPlay(record) }) {
                                Icon(
                                    painterResource(if (record.recordingVideo) R.drawable.ic_videocam else R.drawable.ic_mic),
                                    contentDescription = null,
                                )
                                Text(stringResource(R.string.play_recording), Modifier.padding(start = 8.dp))
                            }
                            IconButton(onClick = { onShare(record) }, modifier = Modifier.padding(start = 8.dp)) {
                                Icon(painterResource(R.drawable.ic_share), contentDescription = stringResource(R.string.share_recording))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = null }) { Text(stringResource(R.string.close)) } },
            dismissButton = {
                TextButton(onClick = {
                    open = null
                    onDelete(record.id)
                }) { Text(stringResource(R.string.delete)) }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            text = { Text(stringResource(R.string.delete_all_calls_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClear()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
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
            Box(thumb.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_videocam), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(record.doorbellName, style = MaterialTheme.typography.titleSmall)
            Text(callSummary(record), style = MaterialTheme.typography.bodySmall, color = resultColor(record.result))
        }
        if (record.recording != null) {
            Icon(
                painterResource(if (record.recordingVideo) R.drawable.ic_videocam else R.drawable.ic_mic),
                contentDescription = stringResource(R.string.recorded),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** "Missed · 8 Dec, 18:42" or "Answered · 1:05 · 8 Dec, 18:42". */
@Composable
private fun callSummary(record: CallRecord): String {
    val context = LocalContext.current
    val result = stringResource(
        when (record.result) {
            CallResult.ANSWERED -> R.string.result_answered
            CallResult.ANSWERED_ELSEWHERE -> R.string.result_answered_elsewhere
            CallResult.MISSED -> R.string.result_missed
            CallResult.DECLINED -> R.string.result_declined
            CallResult.ONGOING -> R.string.result_ongoing
        },
    )
    val time = DateUtils.formatDateTime(
        context, record.startedAt,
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
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }
    }
    val image = bitmap
    if (image != null) {
        Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    }
}
