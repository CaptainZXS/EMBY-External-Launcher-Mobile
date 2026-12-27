package com.mediaremote.app.server

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns

data class SafDocument(
    val uri: Uri,
    val displayName: String,
    val relativePath: String,
    val size: Long,
    val lastModified: Long
)

/** SAF folder access: persists URI permissions and enumerates original documents. */
object SafFolderStore {
    fun takePermission(context: Context, treeUri: Uri): String {
        context.contentResolver.takePersistableUriPermission(
            treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
        return displayName(context, treeUri)
    }

    fun persistedTreeUris(context: Context): List<Uri> =
        context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && it.uri.scheme == ContentResolver.SCHEME_CONTENT }
            .map { it.uri }
            .distinct()

    fun hasPermission(context: Context, treeUri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any {
            it.uri.toString() == treeUri.toString() && it.isReadPermission
        }

    fun displayName(context: Context, treeUri: Uri): String {
        val docId = try { DocumentsContract.getTreeDocumentId(treeUri) } catch (_: Exception) {
            return fallbackName(treeUri)
        }
        val childrenUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return queryDisplayName(context.contentResolver, childrenUri)?.trim().takeUnless { it.isNullOrBlank() }
            ?: fallbackName(treeUri)
    }

    private fun fallbackName(treeUri: Uri): String {
        val segment = treeUri.lastPathSegment ?: return "Media folder"
        val decoded = try { Uri.decode(segment) } catch (_: Exception) { segment }
        val afterColon = decoded.substringAfter(':', decoded).trim('/').trim()
        return afterColon.ifBlank { decoded.trim('/').ifBlank { "Media folder" } }
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { c: Cursor ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val fallback = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    when {
                        idx >= 0 && !c.isNull(idx) -> c.getString(idx)
                        fallback >= 0 && !c.isNull(fallback) -> c.getString(fallback)
                        else -> null
                    }
                } else null
            }
    } catch (_: Exception) {
        null
    }

    fun isTreeAvailable(context: Context, treeUri: Uri): Boolean = try {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        context.contentResolver.query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
            ?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    /** Recursively enumerates documents below a SAF tree. Errors are reported, never thrown. */
    fun walk(
        context: Context,
        treeUri: Uri,
        onError: (String) -> Unit,
        onDocument: (SafDocument) -> Unit
    ) {
        val rootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (ex: Exception) {
            onError("Invalid SAF tree URI: ${ex.message}")
            return
        }
        walkChildren(context, treeUri, rootId, "", onError, onDocument, depth = 0)
    }

    private fun walkChildren(
        context: Context,
        treeUri: Uri,
        parentId: String,
        prefix: String,
        onError: (String) -> Unit,
        onDocument: (SafDocument) -> Unit,
        depth: Int
    ) {
        if (depth > 24) return
        val childrenUri = try {
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        } catch (ex: Exception) {
            onError("SAF enumeration failed for $parentId: ${ex.message}")
            return
        }
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS
        )
        try {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID))
                    val name = c.getString(c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME))
                    val mime = c.getString(c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE))
                    val size = c.getLong(c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE))
                    val modified = c.getLong(c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED))
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        walkChildren(context, treeUri, docId, "$prefix$name/", onError, onDocument, depth + 1)
                    } else {
                        val ext = name.substringAfterLast('.', "")
                        if (MediaNames.isSupported(ext)) {
                            onDocument(SafDocument(docUri, name, "$prefix$name", size, modified))
                        }
                    }
                }
            } ?: onError("SAF provider returned no cursor for $prefix")
        } catch (ex: Exception) {
            onError("SAF folder '$prefix' could not be read: ${ex.message}")
        }
    }
}
