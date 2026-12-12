package io.github.isatten.doorbellus.history

import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingPlaceTest {
    @Test fun `downloads by default`() =
        assertEquals(RecordingPlace.DOWNLOADS, recordingPlace("", downloadsAvailable = true))

    @Test fun `the app when chosen`() = assertEquals(
        RecordingPlace.APP,
        recordingPlace(RECORDINGS_IN_APP, downloadsAvailable = true),
    )

    @Test fun `a chosen folder`() = assertEquals(
        RecordingPlace.FOLDER,
        recordingPlace("content://docs/tree/primary%3ADoorBellus", downloadsAvailable = true),
    )

    @Test fun `the app when downloads cannot be written`() =
        assertEquals(RecordingPlace.APP, recordingPlace("", downloadsAvailable = false))
}
