package com.mediaremote.app

import android.content.Context
import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/**
 * Persistent private-storage artwork cache (filesDir/cache/artwork).
 * Account-isolated directories, atomic writes, integrity checks on read,
 * corrupted-entry recovery and bounded LRU-ish cleanup. Artwork files are
 * unencrypted (no meaningful privacy benefit) but never written to public
 * storage and never mixed between accounts.
 */
class ArtworkStore(context: Context) {
    private val root = File(context.applicationContext.filesDir, "cache/artwork")
    private val writes = AtomicInteger(0)

    fun cacheKey(accountKey: String, itemId: String, type: String, index: Int, tag: String, width: Int): String {
        val raw = "$accountKey|$itemId|$type|$index|$tag|$width"
        return sha256(raw).take(48)
    }

    fun read(accountKey: String, cacheKey: String): ByteArray? {
        return try {
            val file = fileFor(accountKey, cacheKey)
            if (!file.exists() || file.length() <= 0 || file.length() > MAX_IMAGE_BYTES) return null
            val bytes = file.readBytes()
            if (sniffImageMime(bytes) == null) {
                // Corrupted cache entry: remove it so it can be refetched cleanly.
                try { file.delete() } catch (_: Exception) { }
                return null
            }
            try { file.setLastModified(System.currentTimeMillis()) } catch (_: Exception) { }
            bytes
        } catch (_: Exception) {
            null
        }
    }

    fun write(accountKey: String, cacheKey: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES || sniffImageMime(bytes) == null) return false
        return try {
            val target = fileFor(accountKey, cacheKey)
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "${target.name}.tmp-${System.nanoTime()}")
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) {
                target.writeBytes(bytes)
                temp.delete()
            }
            if (writes.incrementAndGet() % 16 == 0) pruneIfNeeded()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun delete(accountKey: String, cacheKey: String) {
        try { fileFor(accountKey, cacheKey).delete() } catch (_: Exception) { }
    }

    fun clearMemoryOnly() {
        // Disk cache intentionally survives refreshes/restarts so artwork stays
        // available offline; callers clear memory LRU separately.
    }

    fun clearAccountDisk(accountKey: String) {
        try { dirFor(accountKey).deleteRecursively() } catch (_: Exception) { }
    }

    fun clearAllDisk() {
        try { root.deleteRecursively() } catch (_: Exception) { }
    }

    fun sizeBytes(): Long {
        return try {
            if (!root.exists()) 0L else root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } catch (_: Exception) { 0L }
    }

    fun fileCount(): Int {
        return try {
            if (!root.exists()) 0 else root.walkTopDown().count { it.isFile }
        } catch (_: Exception) { 0 }
    }

    private fun pruneIfNeeded() {
        try {
            if (!root.exists()) return
            val files = root.walkTopDown().filter { it.isFile }.sortedBy { it.lastModified() }.toList()
            var total = files.sumOf { it.length() }
            var count = files.size
            var i = 0
            while ((total > MAX_CACHE_BYTES || count > MAX_CACHE_FILES) && i < files.size) {
                val file = files[i++]
                val len = file.length()
                if (file.delete()) {
                    total -= len
                    count--
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Artwork prune failed: ${e.message.orEmpty()}")
        }
    }

    private fun dirFor(accountKey: String): File = File(root, sha256(accountKey).take(20))

    private fun fileFor(accountKey: String, cacheKey: String): File =
        File(dirFor(accountKey), "$cacheKey.img")

    companion object {
        private const val TAG = "ArtworkStore"
        private const val MAX_IMAGE_BYTES = 8L * 1024L * 1024L
        private const val MAX_CACHE_BYTES = 160L * 1024L * 1024L
        private const val MAX_CACHE_FILES = 4000

        fun sha256(value: String): String {
            return try {
                val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
                digest.joinToString("") { "%02x".format(it) }
            } catch (_: Exception) { value.hashCode().toString() }
        }

        fun sniffImageMime(bytes: ByteArray): String? {
            fun b(i: Int) = bytes[i].toInt() and 0xFF
            if (bytes.size >= 3 && b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF) return "image/jpeg"
            if (bytes.size >= 8 && b(0) == 0x89 && b(1) == 0x50 && b(2) == 0x4E && b(3) == 0x47 &&
                b(4) == 0x0D && b(5) == 0x0A && b(6) == 0x1A && b(7) == 0x0A
            ) return "image/png"
            if (bytes.size >= 6 && b(0) == 0x47 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x38 &&
                (b(4) == 0x37 || b(4) == 0x39) && b(5) == 0x61
            ) return "image/gif"
            if (bytes.size >= 12 && b(0) == 0x52 && b(1) == 0x49 && b(2) == 0x46 && b(3) == 0x46 &&
                b(8) == 0x57 && b(9) == 0x45 && b(10) == 0x42 && b(11) == 0x50
            ) return "image/webp"
            if (bytes.size >= 2 && b(0) == 0x42 && b(1) == 0x4D) return "image/bmp"
            return null
        }
    }
}
