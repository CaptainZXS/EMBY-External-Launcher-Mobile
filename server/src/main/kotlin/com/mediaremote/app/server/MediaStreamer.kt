package com.mediaremote.app.server

import android.content.Context
import android.net.Uri
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Streams original SAF documents on demand with HTTP Range / seeking support. */
object MediaStreamer {
    /** Returns total byte length of the document, or -1 when unknown. */
    fun length(context: Context, uri: Uri): Long = try {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
            val len = afd.length
            if (len >= 0) len else {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    var total = 0L
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                    }
                    total
                } ?: -1L
            }
        } ?: -1L
    } catch (_: Exception) {
        -1L
    }

    /**
     * Opens an original SAF document positioned at [start]. Uses seekable
     * ParcelFileDescriptor when available, otherwise falls back to skipping.
     */
    fun openAt(context: Context, uri: Uri, start: Long): InputStream? {
        val startSafe = start.coerceAtLeast(0)
        try {
            val afd = context.contentResolver.openAssetFileDescriptor(uri, "r")
            if (afd != null) {
                val offset = afd.startOffset + startSafe
                val fis = FileInputStream(afd.parcelFileDescriptor.fileDescriptor)
                return try {
                    fis.channel.position(offset)
                    SeekableStream(fis, afd)
                } catch (_: IOException) {
                    fis.close()
                    afd.close()
                    skipStream(context, uri, startSafe)
                }
            }
        } catch (_: Exception) { /* try plain stream */ }
        return skipStream(context, uri, startSafe)
    }

    private fun skipStream(context: Context, uri: Uri, start: Long): InputStream? {
        val input = try { context.contentResolver.openInputStream(uri) } catch (_: Exception) { null }
            ?: return null
        var remaining = start
        val buffer = ByteArray(32 * 1024)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read <= 0) {
                input.close()
                return null
            }
            remaining -= read
        }
        return input
    }

    fun copyRange(input: InputStream, output: OutputStream, length: Long) {
        val buffer = ByteArray(64 * 1024)
        var remaining = length
        while (remaining > 0) {
            val want = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, want)
            if (read <= 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
        output.flush()
    }

    private class SeekableStream(
        private val delegate: FileInputStream,
        private val afd: android.content.res.AssetFileDescriptor
    ) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun skip(n: Long): Long = delegate.skip(n)
        override fun available(): Int = delegate.available()
        override fun close() {
            try { delegate.close() } finally { try { afd.close() } catch (_: Exception) { } }
        }
    }
}
