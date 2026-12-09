package io.github.isatten.doorbellus.history

/** Where new call recordings are kept (#49). */
enum class RecordingPlace {
    /** `Download/DoorBellus`, seen from the phone's file manager and a computer. The default. */
    DOWNLOADS,

    /** Inside the app, played only from Calls. */
    APP,

    /** A folder the user chose with Android's folder picker. */
    FOLDER,
}

/** The setting's value for [RecordingPlace.APP]; empty is [RecordingPlace.DOWNLOADS]. */
const val RECORDINGS_IN_APP = "app"

/**
 * Where new recordings go for the setting [folder]: empty for Downloads, [RECORDINGS_IN_APP],
 * or a chosen folder's URI. Without [downloadsAvailable] (Android 9 needs a permission for
 * it) Downloads is the app.
 */
fun recordingPlace(folder: String, downloadsAvailable: Boolean): RecordingPlace = when {
    folder == RECORDINGS_IN_APP -> RecordingPlace.APP
    folder.isNotBlank() -> RecordingPlace.FOLDER
    downloadsAvailable -> RecordingPlace.DOWNLOADS
    else -> RecordingPlace.APP
}
