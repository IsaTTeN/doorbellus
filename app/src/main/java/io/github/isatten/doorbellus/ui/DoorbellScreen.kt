package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.DOORBELL_NAME_MAX
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.HomePicture
import io.github.isatten.doorbellus.data.NameProblem
import io.github.isatten.doorbellus.data.PictureShape
import io.github.isatten.doorbellus.data.RtspPreset
import io.github.isatten.doorbellus.data.nameProblem
import io.github.isatten.doorbellus.home.isEntityId

/**
 * One doorbell's settings: its name, the extension it calls from, its camera and its
 * door code. Stored as they are edited, as Settings: [onChange] gets the whole config.
 * [onDelete] removes the doorbell, after the user confirms.
 */
@Composable
fun DoorbellScreen(
    config: DoorbellConfig,
    doorbell: Doorbell,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
    /** Whether its own photo for the home screen was chosen; [onPickHomePhoto] opens the picker. */
    hasHomePhoto: Boolean,
    onPickHomePhoto: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    val d = doorbell
    fun type(new: Doorbell) = onChange(config.withDoorbell(new), false)
    fun pick(new: Doorbell) = onChange(config.withDoorbell(new), true)
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    SettingsScaffold(
        d.name.ifBlank { stringResource(R.string.default_doorbell_name) },
        onBack,
    ) {
        Field(
            stringResource(R.string.doorbell_name),
            d.name,
            error = when (nameProblem(d, config.doorbells)) {
                NameProblem.EMPTY -> stringResource(R.string.doorbell_name_required)
                NameProblem.TAKEN -> stringResource(R.string.doorbell_name_taken)
                null -> null
            },
            supporting = "${d.name.length}/$DOORBELL_NAME_MAX",
        ) { type(d.copy(name = it.take(DOORBELL_NAME_MAX))) }
        Help(stringResource(R.string.doorbell_name_help))
        Field(stringResource(R.string.doorbell_caller), d.sipCaller) {
            type(d.copy(sipCaller = it))
        }
        Help(stringResource(R.string.doorbell_caller_help))

        Section(stringResource(R.string.section_camera))
        Help(stringResource(R.string.camera_help))
        Field(stringResource(R.string.doorbell_address), d.host, KeyboardType.Uri) {
            type(d.copy(host = it))
        }
        Field(stringResource(R.string.doorbell_user), d.username) { type(d.copy(username = it)) }
        Field(stringResource(R.string.doorbell_password), d.password, password = true) {
            type(d.copy(password = it))
        }

        Text(stringResource(R.string.rtsp_address))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = d.rtspPreset == RtspPreset.DAHUA,
                onClick = { pick(d.copy(rtspPreset = RtspPreset.DAHUA)) },
                label = { Text(stringResource(R.string.rtsp_preset_dahua)) },
            )
            FilterChip(
                selected = d.rtspPreset == RtspPreset.CUSTOM,
                onClick = { pick(d.copy(rtspPreset = RtspPreset.CUSTOM)) },
                label = { Text(stringResource(R.string.rtsp_preset_custom)) },
            )
        }
        if (d.rtspPreset == RtspPreset.CUSTOM) {
            Field(stringResource(R.string.rtsp_main), d.rtspMain, KeyboardType.Uri) {
                type(d.copy(rtspMain = it))
            }
            Field(stringResource(R.string.rtsp_sub), d.rtspSub, KeyboardType.Uri) {
                type(d.copy(rtspSub = it))
            }
            Help(stringResource(R.string.rtsp_custom_help))
            Field(stringResource(R.string.snapshot_address), d.snapshotTemplate, KeyboardType.Uri) {
                type(d.copy(snapshotTemplate = it))
            }
            Help(stringResource(R.string.snapshot_address_help))
        }
        SwitchRow(stringResource(R.string.high_quality), d.highQuality) {
            pick(d.copy(highQuality = it))
        }
        SwitchRow(stringResource(R.string.listen), d.listen, stringResource(R.string.listen_help)) {
            pick(d.copy(listen = it))
        }
        ChoiceRow(
            title = stringResource(R.string.picture_shape),
            choices = PictureShape.entries,
            selected = d.pictureShape,
            onSelect = { pick(d.copy(pictureShape = it)) },
            help = stringResource(R.string.picture_shape_help),
        ) {
            stringResource(
                when (it) {
                    PictureShape.AUTO -> R.string.picture_shape_auto
                    PictureShape.WIDE -> R.string.picture_shape_wide
                    PictureShape.STANDARD -> R.string.picture_shape_standard
                },
            )
        }

        // What its card on the home screen shows: the camera, or a photo for privacy.
        Section(stringResource(R.string.section_home_picture))
        Chips(HomePicture.entries, d.homePicture, { pick(d.copy(homePicture = it)) }) {
            stringResource(
                if (it == HomePicture.CAMERA) {
                    R.string.home_picture_camera
                } else {
                    R.string.home_picture_photo
                },
            )
        }
        if (d.homePicture == HomePicture.PHOTO) {
            OutlinedButton(onClick = onPickHomePhoto, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(
                        if (hasHomePhoto) R.string.change_photo else R.string.choose_photo,
                    ),
                )
            }
        }
        Help(
            stringResource(
                if (d.homePicture == HomePicture.CAMERA) {
                    R.string.home_picture_camera_help
                } else {
                    R.string.home_picture_photo_help
                },
            ),
        )

        Section(stringResource(R.string.section_indoor_camera))
        Help(stringResource(R.string.indoor_camera_help))
        Field(stringResource(R.string.indoor_rtsp), d.indoorRtsp, KeyboardType.Uri) {
            type(d.copy(indoorRtsp = it))
        }
        Field(stringResource(R.string.indoor_user), d.indoorUser) { type(d.copy(indoorUser = it)) }
        Field(stringResource(R.string.indoor_password), d.indoorPassword, password = true) {
            type(d.copy(indoorPassword = it))
        }

        Section(stringResource(R.string.section_door))
        Field(
            stringResource(R.string.dtmf_code),
            d.dtmfCode,
            KeyboardType.Phone,
            password = true,
            accepts = { it.isDigit() || it in "*#," },
        ) { type(d.copy(dtmfCode = it)) }
        Field(
            stringResource(R.string.door_sensor),
            d.doorSensor,
            KeyboardType.Uri,
            error = if (d.doorSensor.isNotBlank() && !isEntityId(d.doorSensor)) {
                stringResource(R.string.door_sensor_invalid)
            } else {
                null
            },
        ) { type(d.copy(doorSensor = it)) }
        Help(stringResource(R.string.door_sensor_help))

        OutlinedButton(
            onClick = { confirmDelete = true },
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
            ),
            modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
        ) {
            Text(stringResource(R.string.delete_doorbell))
        }
    }

    if (confirmDelete) {
        val name = d.name.ifBlank { stringResource(R.string.default_doorbell_name) }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(stringResource(R.string.delete_doorbell_confirm, name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmDelete = false
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
