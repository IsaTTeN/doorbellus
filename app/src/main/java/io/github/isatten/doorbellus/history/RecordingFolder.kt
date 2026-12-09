package io.github.isatten.doorbellus.history

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import android.provider.DocumentsContract
import java.io.File

/*
 * Where recordings go outside the app (#49): `Download/DoorBellus` through MediaStore (no
 * permission needed from Android 10; the app may delete the files it made), or the folder the
 * user chose with Android's folder picker (Storage Access Framework), whose access the app
 * keeps across restarts with a persisted permission; it reaches only that folder.
 */

/** Whether the app can write to Downloads without asking: Android 10 and later. */
val downloadsAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

/**
 * Copies [file] to `Download/DoorBellus` as [name] (Android adds a number if it is taken);
 * returns the new file's URI. Throws if it cannot; nothing is then left behind.
 */
@RequiresApi(Build.VERSION_CODES.Q)
fun copyToDownloads(resolver: ContentResolver, file: File, name: String, mime: String): Uri {
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/DoorBellus")
        put(MediaStore.MediaColumns.IS_PENDING, 1) // hidden from other apps until written
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Could not create $name")
    try {
        resolver.openOutputStream(uri, "w").use { out ->
            requireNotNull(out) { "Could not write $name" }
            file.inputStream().use { it.copyTo(out) }
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        throw e
    }
    return uri
}

/**
 * Where the folder picker opens: the phone's internal storage, where a new folder (e.g.
 * DoorBellus) can be made and chosen. Android doesn't let an app choose the storage's root
 * itself, nor Download's. Without it the picker opens on a list of places that may not show
 * the internal storage at all.
 */
val PICKER_START: Uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:")

/** The access the app keeps on a chosen folder: read to play, write to add and delete. */
const val FOLDER_ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

/** The MIME type of a recording: video when it has the picture, else audio only. */
fun recordingMime(video: Boolean) = if (video) "video/mp4" else "audio/mp4"

/**
 * Copies [file] into the chosen folder [tree] as [name]; returns the new file's URI. Throws
 * if the folder is gone or the app lost its access; nothing is then left behind.
 */
fun copyToFolder(resolver: ContentResolver, tree: Uri, file: File, name: String, mime: String): Uri {
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val doc = DocumentsContract.createDocument(resolver, parent, mime, name) ?: error("Could not create $name")
    try {
        resolver.openOutputStream(doc, "w").use { out ->
            requireNotNull(out) { "Could not write $name" }
            file.inputStream().use { it.copyTo(out) }
        }
    } catch (e: Exception) {
        runCatching { DocumentsContract.deleteDocument(resolver, doc) }
        throw e
    }
    return doc
}

/** Deletes a recording in Downloads or the chosen folder; nothing if it is already gone. */
fun deleteFromFolder(resolver: ContentResolver, uri: String) {
    val u = Uri.parse(uri)
    runCatching {
        if (u.authority == MediaStore.AUTHORITY) resolver.delete(u, null, null) else DocumentsContract.deleteDocument(resolver, u)
    }
}

/** The chosen folder's name as the phone shows it; null if it cannot be read. */
fun folderName(resolver: ContentResolver, tree: String): String? = runCatching {
    val uri = Uri.parse(tree)
    val doc = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
    resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull()

/** Whether a recording outside the app can still be opened (not deleted by the user). */
fun documentExists(resolver: ContentResolver, uri: String): Boolean = runCatching {
    resolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
}.getOrDefault(false)
