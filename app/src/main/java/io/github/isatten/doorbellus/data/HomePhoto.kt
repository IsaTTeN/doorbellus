package io.github.isatten.doorbellus.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/*
 * The photo a doorbell's home card shows instead of its camera (HomePicture.PHOTO): chosen by
 * the user with Android's photo picker, copied into the app's private storage, scaled down.
 */

private val photos = Mutex()

/**
 * Work on the home photos' files: one at a time, in the order asked, so a photo still being
 * saved never ends up over one deleted or restored after it.
 */
internal suspend fun <T> homePhotoWork(work: suspend () -> T): T =
    photos.withLock { withContext(Dispatchers.IO) { work() } }

/** Where [doorbellId]'s home photo is kept; it may not exist. */
fun homePhotoFile(context: Context, doorbellId: String): File =
    File(File(context.filesDir, "home"), "$doorbellId.jpg")

/** Copies the picture at [uri] as [doorbellId]'s home photo, at most [HOME_PHOTO_MAX] px wide; false if it cannot. */
suspend fun saveHomePhoto(context: Context, uri: Uri, doorbellId: String): Boolean = homePhotoWork {
    runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        // Turned as the camera took it (EXIF), and decoded small: a card needs no more.
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val w = info.size.width
            if (w > HOME_PHOTO_MAX) {
                decoder.setTargetSize(HOME_PHOTO_MAX, info.size.height * HOME_PHOTO_MAX / w)
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val file = homePhotoFile(context, doorbellId)
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        check(tmp.renameTo(file))
    }.isSuccess
}

/** The last still taken from [doorbellId]'s camera for its home card; it may not exist. A cache: Android may clear it. */
fun lastStillFile(context: Context, doorbellId: String): File =
    File(File(context.cacheDir, "home"), "$doorbellId.jpg")

/** Forgets [doorbellId]'s home photo and last still, when the doorbell is deleted. */
suspend fun deleteHomePhoto(context: Context, doorbellId: String) = homePhotoWork {
    homePhotoFile(context, doorbellId).delete()
    lastStillFile(context, doorbellId).delete()
    Unit
}

/** The home photos of [doorbellIds] that have one, as they are stored, for a backup. */
internal suspend fun readHomePhotos(
    context: Context,
    doorbellIds: List<String>,
): Map<String, ByteArray> = homePhotoWork {
    doorbellIds.mapNotNull { id ->
        homePhotoFile(context, id).takeIf(File::exists)?.let { id to it.readBytes() }
    }.toMap()
}

/** Leaves exactly [restored] as the home photos, by doorbell: a backup's. */
internal suspend fun replaceHomePhotos(context: Context, restored: Map<String, ByteArray>) =
    homePhotoWork {
        homePhotoFile(context, "x").parentFile?.let { dir ->
            dir.listFiles()?.forEach(File::delete)
            if (restored.isNotEmpty()) dir.mkdirs()
        }
        restored.forEach { (id, jpeg) ->
            // An id is a UUID; never let one reach outside the photos folder.
            if (id.all { it.isLetterOrDigit() || it == '-' }) {
                homePhotoFile(context, id).writeBytes(jpeg)
            }
        }
    }

private const val HOME_PHOTO_MAX = 1280
