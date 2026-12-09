package io.github.isatten.doorbellus.history

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/*
 * The folder the user chose for the recordings (#49), through Android's folder picker
 * (Storage Access Framework). The app keeps its access across restarts with a persisted
 * permission; it reaches only that folder.
 */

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

/** Deletes a recording in the chosen folder; nothing if it is already gone. */
fun deleteFromFolder(resolver: ContentResolver, uri: String) {
    runCatching { DocumentsContract.deleteDocument(resolver, Uri.parse(uri)) }
}

/** The chosen folder's name as the phone shows it; null if it cannot be read. */
fun folderName(resolver: ContentResolver, tree: String): String? = runCatching {
    val uri = Uri.parse(tree)
    val doc = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
    resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull()

/** Whether a recording in the chosen folder can still be opened (not deleted by the user). */
fun documentExists(resolver: ContentResolver, uri: String): Boolean = runCatching {
    resolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
}.getOrDefault(false)
