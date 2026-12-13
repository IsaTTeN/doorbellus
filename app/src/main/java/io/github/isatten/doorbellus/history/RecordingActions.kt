package io.github.isatten.doorbellus.history

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.isatten.doorbellus.R

/*
 * What the call history does with a call's recording: open it in a player, or send it.
 */

/**
 * Opens [record]'s recording in the system's player: from the chosen folder, or from the
 * app's own storage through its FileProvider.
 */
internal fun Activity.playRecording(history: CallHistory, record: CallRecord) {
    val uri = recordingUri(history, record) ?: return
    try {
        startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, recordingMime(record.recordingVideo))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(this, R.string.no_player, Toast.LENGTH_LONG).show()
    }
}

/** Sends [record]'s recording with the app the user picks (Signal, mail...). */
internal fun Activity.shareRecording(history: CallHistory, record: CallRecord) {
    val uri = recordingUri(history, record) ?: return
    val send = Intent(Intent.ACTION_SEND)
        .setType(recordingMime(record.recordingVideo))
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(send, getString(R.string.share_recording)))
}

/**
 * Where another app can read [record]'s recording: in the chosen folder, or in the app's own
 * storage through its FileProvider. Null, with a message, if it was deleted from its folder.
 */
private fun Activity.recordingUri(history: CallHistory, record: CallRecord): Uri? {
    val name = record.recording ?: return null
    if (!isDocument(name)) {
        return FileProvider.getUriForFile(this, "$packageName.files", history.recordingFile(name))
    }
    if (documentExists(contentResolver, name)) return Uri.parse(name)
    Toast.makeText(this, R.string.recording_missing, Toast.LENGTH_LONG).show()
    return null
}
