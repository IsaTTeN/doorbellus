package io.github.isatten.doorbellus.history

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.sip.SipEngine
import io.github.isatten.doorbellus.video.RecordedVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId

/** Records the camera while a call rings, for missed calls: see RtspRecorder. */
internal interface MissedCallVideo {
    /**
     * Starts recording call [callId] from [doorbell]'s camera, in its picture's shape; a
     * recording in progress is dropped.
     */
    fun start(callId: Long, doorbell: Doorbell)

    /**
     * Stops recording call [callId]. Only when [keep] (the call was missed): returns its
     * video, an MP4 for the caller to store and delete; null if it has none.
     */
    suspend fun stop(callId: Long, keep: Boolean): File?
}

/**
 * Writes each call to the [history], with the caller's photo, fetched when it rings, and its
 * recording, once it has ended. Runs in [scope], the background service's (its main thread;
 * files and network on the IO one), from [start] until that is cancelled.
 */
internal class CallHistoryWriter(
    private val scope: CoroutineScope,
    private val engine: SipEngine,
    private val config: Flow<DoorbellConfig>,
    private val history: CallHistory,
    private val resolver: ContentResolver,
    /** A recorded call's video, without its sound; null if it has none. */
    private val videoOf: suspend (callId: Long) -> RecordedVideo?,
    private val missedVideo: MissedCallVideo,
    /** Told once of each missed call, with its photo's fetch, if any. */
    private val onMissed: suspend (record: CallRecord, photo: Job?) -> Unit,
) {
    // The settings as they are now.
    private var doorbells = emptyList<Doorbell>()

    @Volatile private var days = DEFAULT_HISTORY_DAYS
    private var recordMissed = false

    private val writes = Channel<CallRecord>(Channel.UNLIMITED)

    private var record: CallRecord? = null // the last call, as it is now
    private var snapshot: Job? = null // the call's caller photo, while it is fetched
    private var ringingVideoOf: Long? = null // the call the missed-call video records

    fun start() {
        scope.launch {
            config.collect {
                doorbells = it.doorbells
                days = it.historyDays
                recordMissed = it.recordMissed
            }
        }
        writeRecords()
        storeRecordings()
        followCalls()
    }

    /** Writes the calls' records, one at a time, and cleans up old calls after each call. */
    private fun writeRecords() {
        scope.launch(Dispatchers.IO) {
            for (record in writes) {
                runCatching {
                    history.put(record)
                }.onFailure {
                    if (it is CancellationException) throw it // the service stopped: not an error
                    Log.e(TAG, "Call history not written", it)
                }
                if (record.endedAt != null) {
                    runCatching { history.prune(System.currentTimeMillis(), days) }
                        .onFailure {
                            if (it is CancellationException) throw it
                            Log.w(TAG, "Old call history not cleaned up", it)
                        }
                }
            }
        }
    }

    /**
     * A call's recording, once it has ended: to M4A, with the video if recorded, then into
     * its history entry and the chosen folder.
     */
    private fun storeRecordings() {
        scope.launch(Dispatchers.IO) {
            engine.recordings.collect { (callId, wav) ->
                val video = videoOf(callId) // video-only MP4, if any picture came
                val audio = File(wav.parentFile, "$callId.m4a")
                val merged = File(wav.parentFile, "$callId.mp4")
                try {
                    wavToM4a(wav, audio)
                    // Video and audio share their time origin: one MP4, in sync.
                    val made = video?.let { v ->
                        runCatching {
                            mergeTracks(listOf(v.file to v.startUs, audio to 0L), merged)
                        }
                            .onFailure {
                                Log.e(TAG, "Could not add the video, keeping the audio", it)
                            }
                            .getOrNull()?.let { merged }
                    } ?: audio
                    val withVideo = made == merged
                    keepRecording(callId, made, withVideo)
                    Log.i(TAG, "Call recorded: ${made.extension} (${made.length() / 1024} KB)")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Could not encode the recording", e)
                } finally {
                    wav.delete()
                    audio.delete()
                    merged.delete()
                    video?.file?.delete()
                }
            }
        }
    }

    /** Follows the calls without suspending, to keep up with their states; the writes queue up. */
    private fun followCalls() {
        scope.launch {
            engine.call.collect { state ->
                val next = followCall(record, state, System.currentTimeMillis(), doorbells)
                    ?: return@collect
                if (next == record) return@collect
                val started = record?.id != next.id
                val missed = justMissed(record, next)
                val video = ringingVideo(record, next, ringingVideoOf == next.id, recordMissed)
                record = next
                writes.trySend(next)
                val doorbell = doorbells.firstOrNull { it.id == next.doorbellId }
                when (video) {
                    RingingVideo.START -> doorbell?.takeIf { it.isCameraComplete }?.let {
                        ringingVideoOf = next.id
                        missedVideo.start(next.id, it)
                    }
                    RingingVideo.KEEP, RingingVideo.DROP -> {
                        ringingVideoOf = null
                        val keep = video == RingingVideo.KEEP
                        launch(Dispatchers.IO) { storeMissedVideo(next.id, keep) }
                    }
                    RingingVideo.NONE -> Unit
                }
                if (started) {
                    snapshot = doorbell?.let { bell ->
                        launch(Dispatchers.IO) {
                            val jpeg = fetchSnapshot(bell) ?: return@launch
                            runCatching {
                                history.setPhoto(next.id, history.savePhoto(next.id, jpeg))
                            }
                                .onFailure {
                                    if (it is CancellationException) throw it
                                    Log.e(TAG, "Caller photo not stored", it)
                                }
                        }
                    }
                }
                if (missed) {
                    val photo = snapshot
                    launch(Dispatchers.IO) { onMissed(next, photo) }
                }
            }
        }
    }

    /**
     * Stops the missed-call video of call [callId]; when [keep] (the call was missed), stores
     * it as the call's recording, where the recordings go, under their limits.
     */
    private suspend fun storeMissedVideo(callId: Long, keep: Boolean) {
        val video = runCatching { missedVideo.stop(callId, keep) }
            .onFailure {
                if (it is CancellationException) throw it
                Log.e(TAG, "Missed call video not made", it)
            }
            .getOrNull() ?: return
        try {
            keepRecording(callId, video, withVideo = true)
            Log.i(TAG, "Missed call recorded (${video.length() / 1024} KB)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Missed call video not stored", e)
        } finally {
            video.delete()
        }
    }

    /** Stores call [callId]'s recording [made], then deletes the recordings past their limits. */
    private suspend fun keepRecording(callId: Long, made: File, withVideo: Boolean) {
        val settings = config.first()
        val stored = storeRecording(callId, made, withVideo, settings.recordingFolder)
        history.setRecording(callId, stored, made.length(), withVideo)
        history.pruneRecordings(
            System.currentTimeMillis(),
            settings.recordingDays,
            settings.recordingMaxBytes,
        )
    }

    /**
     * Keeps call [callId]'s recording [made] where the setting [folder] says (see
     * recordingPlace): outside the app named after its time and doorbell, else, or if that
     * fails (folder gone, access lost), in the history's own. Returns the name for
     * [CallRecord.recording].
     */
    private fun storeRecording(callId: Long, made: File, video: Boolean, folder: String): String {
        val place = recordingPlace(folder, downloadsAvailable)
        if (place != RecordingPlace.APP) {
            val call = history.records.value.firstOrNull { it.id == callId }
            val name = recordingFileName(
                call?.startedAt ?: System.currentTimeMillis(),
                call?.doorbellName.orEmpty(),
                made.extension,
                ZoneId.systemDefault(),
            )
            val mime = recordingMime(video)
            runCatching {
                if (place == RecordingPlace.FOLDER) {
                    copyToFolder(resolver, Uri.parse(folder), made, name, mime)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    copyToDownloads(resolver, made, name, mime)
                } else {
                    error("No Downloads before Android 10")
                }
            }
                .onSuccess { return it.toString() }
                .onFailure { Log.e(TAG, "Could not save to $place, keeping it in the app", it) }
        }
        val file = history.newRecordingFile(callId, made.extension)
        made.copyTo(file, overwrite = true)
        return file.name
    }
}
