package io.github.isatten.doorbellus.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/*
 * Making and restoring a settings backup (#63) on the phone: the stored settings and the
 * doorbells' own home photos in, the encrypted file out (see Backup.kt), and back.
 */

/** The encrypted backup of everything [settings] holds, and the home photos. Takes about a second. */
suspend fun makeBackup(context: Context, settings: DoorbellSettings, password: CharArray): ByteArray {
    val stored = settings.export()
    return withContext(Dispatchers.Default) {
        val ids = stored[Keys.doorbellIds.name].let { it as? String }.orEmpty().split(',').filter { it.isNotBlank() }
        val photos = ids.mapNotNull { id ->
            homePhotoFile(context, id).takeIf(File::exists)?.let { id to it.readBytes() }
        }.toMap()
        encryptBackup(BackupContent(stored, photos), password)
    }
}

/**
 * Replaces every setting and home photo with the backup [file]'s. Throws [BackupException]
 * before changing anything if the backup can't be opened with [password].
 */
suspend fun restoreBackup(context: Context, settings: DoorbellSettings, file: ByteArray, password: CharArray) {
    val content = withContext(Dispatchers.Default) { decryptBackup(file, password) }
    // The settings first, in one write: if the photos then fail, only pictures are missing.
    settings.import(content.settings)
    withContext(Dispatchers.IO) {
        homePhotoFile(context, "x").parentFile?.let { dir ->
            dir.listFiles()?.forEach(File::delete)
            if (content.homePhotos.isNotEmpty()) dir.mkdirs()
        }
        content.homePhotos.forEach { (id, jpeg) ->
            // An id is a UUID; never let one reach outside the photos folder.
            if (id.all { it.isLetterOrDigit() || it == '-' }) homePhotoFile(context, id).writeBytes(jpeg)
        }
    }
}

/**
 * The bytes of a backup file from [input], or null if it is larger than [limit]: a wrong
 * file picked by mistake (a video, say) must not fill the memory before it is turned down.
 */
fun readBackupFile(input: InputStream, limit: Long = BACKUP_MAX_BYTES): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) return out.toByteArray()
        total += n
        if (total > limit) return null
        out.write(buffer, 0, n)
    }
}
