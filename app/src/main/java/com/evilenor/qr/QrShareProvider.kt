// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Hands private files to other apps without any storage permission:
 *  - content://…/<name>      → downloaded update APK in files/update (for the package installer)
 *  - content://…/qr/<name>   → a created QR image in cache/qr (for the Share sheet)
 */
class QrShareProvider : ContentProvider() {

    override fun onCreate() = true

    private fun fileFor(uri: Uri): File {
        val segs = uri.pathSegments
        val ctx = context ?: throw FileNotFoundException()
        val dir: File
        val name: String
        if (segs.size == 2 && segs[0] == "qr") {
            dir = File(ctx.cacheDir, "qr"); name = segs[1]
        } else if (segs.size == 1) {
            dir = File(ctx.filesDir, "update"); name = segs[0]
        } else throw FileNotFoundException()
        if (name.contains('/') || name.contains('\\') || name.contains("..")) throw FileNotFoundException()
        val f = File(dir, name)
        if (!f.isFile) throw FileNotFoundException()
        return f
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("read only")
        return ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? {
        // Only answer for files that actually exist; a made-up URI must not claim
        // to be an APK (or a PNG) and get handed to the installer or the share sheet.
        try {
            fileFor(uri)
        } catch (_: Exception) {
            return null
        }
        return if (uri.pathSegments.firstOrNull() == "qr") "image/png"
        else "application/vnd.android.package-archive"
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val f = try { fileFor(uri) } catch (_: Exception) { return null }
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val c = MatrixCursor(cols)
        c.addRow(cols.map { if (it == OpenableColumns.SIZE) f.length() else f.name })
        return c
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "com.evilenor.qr.share"
        fun uriFor(name: String): Uri = Uri.parse("content://$AUTHORITY/${Uri.encode(name)}")
        fun qrUri(name: String): Uri = Uri.parse("content://$AUTHORITY/qr/${Uri.encode(name)}")
    }
}
