package com.example.controller

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

// Hands files of this app to the browser apps (they get read permission with each launch):
//   /pasted.txt          the text pasted from the clipboard
//   /remote_txt.txt      the txt sent by the other phone
//   /remote/<name>       the images sent by the other phone
class TextProvider : ContentProvider() {

    companion object {
        const val AUTH = "com.example.controller.textprovider"
        const val URI = "content://com.example.controller.textprovider/pasted.txt"
        const val TYPED_URI = "content://com.example.controller.textprovider/typed.txt"
        const val REMOTE_TXT_URI = "content://com.example.controller.textprovider/remote_txt.txt"
        const val REMOTE_IMG_BASE = "content://com.example.controller.textprovider/remote/"

        fun file(ctx: Context): File {
            return File(ctx.filesDir, "pasted.txt")
        }

        fun typedFile(ctx: Context): File {
            return File(ctx.filesDir, "typed.txt")
        }

        fun remoteDir(ctx: Context): File {
            return File(ctx.filesDir, "remote")
        }

        fun resolve(ctx: Context, uri: Uri): File? {
            val segs = uri.pathSegments
            if (segs.size == 1) {
                if (segs[0] == "pasted.txt") return file(ctx)
                if (segs[0] == "remote_txt.txt") return File(ctx.filesDir, "remote_txt.txt")
                if (segs[0] == "typed.txt") return typedFile(ctx)
                return null
            }
            if (segs.size == 2 && segs[0] == "remote") {
                val n = segs[1]
                if (n.contains("/") || n.contains("\\") || n == ".." || n == ".") return null
                return File(remoteDir(ctx), n)
            }
            return null
        }
    }

    override fun onCreate(): Boolean {
        return true
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        val f = resolve(ctx, uri) ?: return null
        val last = uri.lastPathSegment
        val shown = if (last == "remote_txt.txt" || last == "typed.txt") "prompt.txt" else f.name
        val cols: Array<String> = if (projection == null) {
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        } else {
            Array(projection.size) { projection[it] }
        }
        val c = MatrixCursor(cols)
        val row = arrayOfNulls<Any>(cols.size)
        for (k in cols.indices) {
            if (cols[k] == OpenableColumns.DISPLAY_NAME) row[k] = shown
            if (cols[k] == OpenableColumns.SIZE) row[k] = f.length()
        }
        c.addRow(row)
        return c
    }

    override fun getType(uri: Uri): String? {
        val n = uri.lastPathSegment ?: return "application/octet-stream"
        val dot = n.lastIndexOf('.')
        if (dot < 0) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(dot + 1).lowercase())
            ?: "application/octet-stream"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val ctx = context ?: throw FileNotFoundException("no context")
        val f = resolve(ctx, uri)
        if (f == null || !f.exists()) throw FileNotFoundException("no such file")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        return null
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        return 0
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
        return 0
    }
}
