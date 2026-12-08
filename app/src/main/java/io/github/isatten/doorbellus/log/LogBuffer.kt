package io.github.isatten.doorbellus.log

import java.io.File
import java.io.FileOutputStream

/**
 * Ring buffer of JSON lines in the app's own files, waiting to be uploaded.
 *
 * Lines go to the current segment; once it reaches [segmentBytes] a new one starts.
 * Closed segments are the upload batches, oldest first, and are deleted once the
 * server has them. If the server stays out of reach, the oldest segments are dropped
 * to keep the total under [maxBytes]. Segments survive a restart of the app.
 */
class LogBuffer(
    private val dir: File,
    private val segmentBytes: Long = 256 * 1024,
    private val maxBytes: Long = 5L * 1024 * 1024,
) {
    private var current: File
    private var out: FileOutputStream? = null

    /** Bytes dropped because the buffer was full, since the last [takeDropped]. */
    private var dropped = 0L

    init {
        dir.mkdirs()
        current = segment(nextSeq())
    }

    @Synchronized
    fun append(line: String) {
        val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
        if (current.length() > 0 && current.length() + bytes.size > segmentBytes) rotate()
        val o = out ?: FileOutputStream(current, true).also { out = it }
        o.write(bytes)
        o.flush()
    }

    /** Closes the current segment (if it has anything) so it can be uploaded. */
    @Synchronized
    fun rotate() {
        if (current.length() == 0L) return
        out?.close()
        out = null
        current = segment(nextSeq())
        trim()
    }

    /** Segments ready to upload, oldest first. */
    @Synchronized
    fun closedSegments(): List<File> = segments().filter { it != current }

    @Synchronized
    fun delete(segment: File) {
        if (segment != current) segment.delete()
    }

    /** Deletes everything, also the current segment. */
    @Synchronized
    fun clear() {
        out?.close()
        out = null
        segments().forEach { it.delete() }
        current = segment(nextSeq())
        dropped = 0
    }

    @Synchronized
    fun takeDropped(): Long = dropped.also { dropped = 0 }

    @Synchronized
    fun totalBytes(): Long = segments().sumOf { it.length() }

    private fun trim() {
        var total = totalBytes()
        for (old in closedSegments()) {
            if (total <= maxBytes) break
            total -= old.length()
            dropped += old.length()
            old.delete()
        }
    }

    private fun segments(): List<File> =
        (dir.listFiles { f -> f.name.endsWith(SUFFIX) } ?: emptyArray()).sortedBy { it.name }

    private fun nextSeq(): Long =
        (segments().mapNotNull { it.name.removeSuffix(SUFFIX).toLongOrNull() }.maxOrNull() ?: 0) + 1

    private fun segment(seq: Long) = File(dir, "%012d%s".format(seq, SUFFIX))

    private companion object {
        const val SUFFIX = ".jsonl"
    }
}
