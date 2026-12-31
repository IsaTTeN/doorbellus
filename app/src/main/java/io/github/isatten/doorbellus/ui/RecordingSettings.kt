package io.github.isatten.doorbellus.ui

import android.text.format.Formatter
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.history.KEEP_FOREVER
import io.github.isatten.doorbellus.history.RECORDINGS_IN_APP
import io.github.isatten.doorbellus.history.RECORDING_DAYS_CHOICES
import io.github.isatten.doorbellus.history.RECORDING_SPACE_CHOICES_MB
import io.github.isatten.doorbellus.history.RecordingPlace
import io.github.isatten.doorbellus.history.downloadsAvailable
import io.github.isatten.doorbellus.history.recordingPlace

/**
 * Recording answered calls: the voices, or the video with them, where to keep them and
 * for how long. Turning recording on asks first: it may need the other side's consent.
 */
@Composable
internal fun RecordingSettings(
    config: DoorbellConfig,
    recordingsBytes: Pair<Long, Long>,
    folderName: String?,
    onPickFolder: () -> Unit,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    // What is asked to be recorded, waiting for the user's yes: asked only when nothing is
    // recorded yet, the notice being about recording visitors at all.
    var confirm by rememberSaveable { mutableStateOf<Recorded?>(null) }
    fun record(what: Recorded) = onChange(
        when (what) {
            Recorded.AUDIO -> config.copy(recordCalls = true)
            Recorded.VIDEO -> config.copy(recordCalls = true, recordVideo = true)
            Recorded.MISSED -> config.copy(recordMissed = true)
        },
        true,
    )
    fun turnOn(what: Recorded) = if (config.recordsAnything) record(what) else confirm = what

    // The video records the voices too: the voices' switch then shows on, and greyed.
    SwitchRow(
        stringResource(R.string.record_calls),
        config.recordsAudio,
        stringResource(R.string.record_calls_help),
        enabled = !config.recordVideo,
    ) {
        if (it) {
            turnOn(Recorded.AUDIO)
        } else {
            onChange(config.copy(recordCalls = false), true)
        }
    }
    SwitchRow(
        stringResource(R.string.record_video),
        config.recordVideo,
        stringResource(R.string.record_video_help),
    ) {
        if (it) {
            turnOn(Recorded.VIDEO)
        } else {
            onChange(config.copy(recordVideo = false), true)
        }
    }
    SwitchRow(
        stringResource(R.string.record_missed),
        config.recordMissed,
        stringResource(R.string.record_missed_help),
    ) {
        if (it) {
            turnOn(Recorded.MISSED)
        } else {
            onChange(config.copy(recordMissed = false), true)
        }
    }
    confirm?.let { what ->
        val missed = what == Recorded.MISSED
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = {
                Text(stringResource(if (missed) R.string.record_missed else R.string.record_calls))
            },
            text = {
                Text(
                    stringResource(
                        if (missed) R.string.record_missed_notice else R.string.record_calls_notice,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    record(what)
                }) { Text(stringResource(R.string.record_calls_turn_on)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (!config.recordsAnything) return

    // Where: the app (the default), Downloads, or a folder from Android's picker.
    val place = recordingPlace(config.recordingFolder, downloadsAvailable)
    val places = if (downloadsAvailable) {
        RecordingPlace.entries
    } else {
        listOf(
            RecordingPlace.APP,
            RecordingPlace.FOLDER,
        )
    }
    ChoiceRow(
        stringResource(R.string.recording_folder),
        places,
        place,
        onSelect = { chosen ->
            when (chosen) {
                RecordingPlace.DOWNLOADS -> onChange(config.copy(recordingFolder = ""), true)
                RecordingPlace.APP ->
                    onChange(config.copy(recordingFolder = RECORDINGS_IN_APP), true)
                RecordingPlace.FOLDER -> onPickFolder()
            }
        },
        help = when (place) {
            RecordingPlace.DOWNLOADS -> stringResource(R.string.recording_place_downloads_help)
            RecordingPlace.APP -> stringResource(R.string.recording_folder_app)
            RecordingPlace.FOLDER -> if (folderName == null) {
                stringResource(R.string.recording_folder_unavailable)
            } else {
                stringResource(R.string.recording_place_folder_help)
            }
        } + " " + stringResource(R.string.recording_folder_help),
    ) {
        when (it) {
            RecordingPlace.DOWNLOADS -> stringResource(R.string.recording_place_downloads)
            RecordingPlace.APP -> stringResource(R.string.recording_place_app)
            RecordingPlace.FOLDER -> if (place == RecordingPlace.FOLDER && folderName != null) {
                folderName
            } else {
                stringResource(R.string.recording_place_folder)
            }
        }
    }

    ChoiceRow(
        stringResource(R.string.recording_days),
        RECORDING_DAYS_CHOICES,
        config.recordingDays,
        onSelect = { onChange(config.copy(recordingDays = it), true) },
        help = stringResource(R.string.recording_days_help),
    ) { days ->
        if (days == KEEP_FOREVER) {
            stringResource(R.string.recording_days_never)
        } else {
            pluralStringResource(R.plurals.history_n_days, days, days)
        }
    }

    val context = LocalContext.current
    val (counted, kept) = recordingsBytes
    ChoiceRow(
        stringResource(R.string.recording_space),
        RECORDING_SPACE_CHOICES_MB,
        config.recordingMaxMb,
        onSelect = { onChange(config.copy(recordingMaxMb = it), true) },
        help = if (kept > 0) {
            stringResource(
                R.string.recording_space_help_kept,
                Formatter.formatShortFileSize(context, counted),
                Formatter.formatShortFileSize(context, kept),
            )
        } else {
            stringResource(
                R.string.recording_space_help,
                Formatter.formatShortFileSize(context, counted),
            )
        },
    ) { mb ->
        when {
            mb == 0 -> stringResource(R.string.recording_space_unlimited)
            mb >= 1000 -> "${mb / 1000} GB"
            else -> "$mb MB"
        }
    }
}

/** What a recording switch turns on. */
private enum class Recorded { AUDIO, VIDEO, MISSED }
