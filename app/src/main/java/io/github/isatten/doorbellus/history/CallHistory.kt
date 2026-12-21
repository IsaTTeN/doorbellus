package io.github.isatten.doorbellus.history

import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The call history, kept in the app's private storage: `calls.json` and a `photos`
 * folder in [dir]. Never backed up nor shared (allowBackup=false). Each change rewrites the
 * file through a temporary one, so a crash never leaves it half written.
 *
 * Recordings are in [dir] too, or outside the app (Downloads, a folder the user
 * chose): those, `content:` URIs, are deleted with [deleteDocument].
 */
class CallHistory(
    private val dir: File,
    scope: CoroutineScope,
    private val deleteDocument: (uri: String) -> Unit = {},
) {
    private val file = File(dir, "calls.json")
    private val photos = File(dir, "photos")
    private val recordings = File(dir, "recordings")
    private val lock = Mutex()
    private val _records = MutableStateFlow<List<CallRecord>>(emptyList())

    /** Newest first. */
    val records: StateFlow<List<CallRecord>> = _records.asStateFlow()

    init {
        scope.launch { change { it } }
    }

    /**
     * Adds [record], or replaces the one with its id, keeping its photo and recording if
     * [record] has none (they arrive apart from the call's states), and its Keep: the user
     * may keep a call while it still rings or goes on. A recording keeps its size and
     * kind with it: an MP4 must not turn into audio only, nor its size go missing.
     */
    suspend fun put(record: CallRecord) = change { list ->
        val old = list.firstOrNull { it.id == record.id }
        val recorded = if (record.recording == null && old?.recording != null) old else record
        val kept = record.copy(
            photo = record.photo ?: old?.photo,
            recording = recorded.recording,
            recordingBytes = recorded.recordingBytes,
            recordingVideo = recorded.recordingVideo,
            pinned = record.pinned || old?.pinned == true,
        )
        listOf(kept) + list.filter { it.id != record.id }
    }

    /**
     * Sets the recording of call [id] ([name], see [CallRecord.recording]), if the call is
     * still in the history; else deletes the recording.
     */
    suspend fun setRecording(id: Long, name: String, bytes: Long, video: Boolean) = change { list ->
        if (list.none { it.id == id }) deleteRecording(name)
        list.map {
            if (it.id == id) {
                it.copy(recording = name, recordingBytes = bytes, recordingVideo = video)
            } else {
                it
            }
        }
    }

    /**
     * Deletes the recordings older than [days] and, past [maxBytes], the oldest ones (see
     * [recordingsToDrop]); their calls stay in the history.
     */
    suspend fun pruneRecordings(now: Long, days: Int, maxBytes: Long) = change { list ->
        val drop = recordingsToDrop(list, now, days, maxBytes) { r ->
            r.recordingBytes
                ?: r.recording?.takeUnless(::isDocument)?.let { File(recordings, it).length() }
                ?: 0L
        }
        list.map { r ->
            if (r.id !in drop) return@map r
            r.recording?.let(::deleteRecording)
            r.copy(recording = null, recordingBytes = null, recordingVideo = false)
        }
    }

    /** Where call [id]'s recording goes, before [setRecording]: `mp4` with video, `m4a` audio only. */
    fun newRecordingFile(id: Long, extension: String = "m4a"): File =
        File(recordings.apply { mkdirs() }, "$id.$extension")

    fun recordingFile(name: String): File = File(recordings, name)

    /** Sets the photo of call [id], if it is still in the history. */
    suspend fun setPhoto(id: Long, name: String) = change { list ->
        list.map { if (it.id == id) it.copy(photo = name) else it }
    }

    suspend fun delete(id: Long) = change { list ->
        list.firstOrNull { it.id == id }?.let(::deleteFiles)
        list.filter { it.id != id }
    }

    /** Deletes every call but the pinned ones, which only the user deletes, one by one. */
    suspend fun clear() = change { list ->
        list.filterNot { it.pinned }.forEach(::deleteFiles)
        list.filter { it.pinned }
    }

    /**
     * Marks call [id] to keep through every cleanup, or not. Unkept, it goes at the
     * next cleanup (after a call), not at once: a stray tap can still be undone.
     */
    suspend fun setPinned(id: Long, pinned: Boolean) = change { list ->
        list.map { if (it.id == id) it.copy(pinned = pinned) else it }
    }

    /** Drops what is older than [days] of history, photos included. */
    suspend fun prune(now: Long, days: Int) = change { list ->
        val keep = kept(list, now, days)
        val ids = keep.map { it.id }.toSet()
        list.filter { it.id !in ids }.forEach(::deleteFiles)
        keep
    }

    /** Stores the caller's photo of call [id]; returns its name for [CallRecord.photo]. */
    suspend fun savePhoto(id: Long, jpeg: ByteArray): String = withContext(Dispatchers.IO) {
        photos.mkdirs()
        val name = "$id.jpg"
        val tmp = File(photos, "$name.tmp")
        tmp.writeBytes(jpeg)
        if (!tmp.renameTo(File(photos, name))) error("Could not store photo $name")
        name
    }

    fun photoFile(name: String): File = File(photos, name)

    /** A call's photo and recording, when the call leaves the history. */
    private fun deleteFiles(record: CallRecord) {
        record.photo?.let { File(photos, it).delete() }
        record.recording?.let(::deleteRecording)
    }

    private fun deleteRecording(name: String) {
        if (isDocument(name)) {
            runCatching { deleteDocument(name) }
        } else {
            File(recordings, name).delete()
        }
    }

    /** Reads the stored list on first use, applies [edit] and writes it back. */
    private suspend fun change(edit: (List<CallRecord>) -> List<CallRecord>) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val current = if (loaded) _records.value else read().also { loaded = true }
                val next = edit(current).sortedByDescending { it.startedAt }
                if (next != current || !file.exists()) write(next)
                _records.value = next
            }
        }

    private var loaded = false

    private fun read(): List<CallRecord> = try {
        if (file.exists()) decodeRecords(file.readText()) else emptyList()
    } catch (e: Exception) {
        Log.e(TAG, "Call history unreadable, starting a new one", e)
        emptyList()
    }

    private fun write(records: List<CallRecord>) {
        dir.mkdirs()
        val tmp = File(dir, "calls.json.tmp")
        tmp.writeText(encodeRecords(records))
        if (!tmp.renameTo(file)) Log.e(TAG, "Could not store the call history")
    }
}

/** The stored form of the history. Field names are a contract with stored histories. */
internal fun encodeRecords(records: List<CallRecord>): String = JSONArray().apply {
    records.forEach { r ->
        put(
            JSONObject()
                .put("id", r.id)
                .put("started", r.startedAt)
                .put("doorbell", r.doorbellId)
                .put("name", r.doorbellName)
                .put("result", r.result.key)
                .apply {
                    r.answeredAt?.let { put("answered", it) }
                    r.endedAt?.let { put("ended", it) }
                    r.photo?.let { put("photo", it) }
                    r.recording?.let { put("recording", it) }
                    r.recordingBytes?.let { put("recording_bytes", it) }
                    if (r.recordingVideo) put("recording_video", true)
                    if (r.pinned) put("pinned", true)
                    r.transferredTo?.let { put("transferred_to", it) }
                    if (r.outgoing) put("outgoing", true)
                },
        )
    }
}.toString()

/** Reads [encodeRecords]'s output; skips entries it cannot read. */
internal fun decodeRecords(text: String): List<CallRecord> {
    val array = JSONArray(text)
    return (0 until array.length()).mapNotNull { i ->
        val o = array.optJSONObject(i) ?: return@mapNotNull null
        if (!o.has("id") || !o.has("started")) return@mapNotNull null
        CallRecord(
            id = o.getLong("id"),
            startedAt = o.getLong("started"),
            doorbellId = o.optString("doorbell"),
            doorbellName = o.optString("name"),
            result = CallResult.fromKey(o.optString("result")),
            answeredAt = if (o.has("answered")) o.getLong("answered") else null,
            endedAt = if (o.has("ended")) o.getLong("ended") else null,
            photo = if (o.has("photo")) o.getString("photo") else null,
            recording = if (o.has("recording")) o.getString("recording") else null,
            recordingBytes = if (o.has("recording_bytes")) o.getLong("recording_bytes") else null,
            // Recordings from before the field: an MP4 has the video.
            recordingVideo = o.optBoolean(
                "recording_video",
                o.optString("recording").endsWith(".mp4"),
            ),
            pinned = o.optBoolean("pinned"),
            transferredTo = if (o.has("transferred_to")) o.getString("transferred_to") else null,
            outgoing = o.optBoolean("outgoing"),
        )
    }
}

/** Whether a [CallRecord.recording] is outside the app (Downloads or the user's folder), a `content:` URI. */
fun isDocument(recording: String): Boolean = recording.startsWith("content:")
