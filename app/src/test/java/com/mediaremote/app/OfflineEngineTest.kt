package com.mediaremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure unit checks for the persistence/offline/local-media engine helpers. */
class OfflineEngineTest {

    @Test
    fun artworkIntegritySniffingAcceptsRealImagesAndRejectsHtml() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0)
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)
        assertEquals("image/jpeg", ArtworkStore.sniffImageMime(jpeg))
        assertEquals("image/png", ArtworkStore.sniffImageMime(png))
        assertEquals("image/webp", ArtworkStore.sniffImageMime(webp))
        assertNull(ArtworkStore.sniffImageMime("<html>not an image</html>".toByteArray()))
        assertNull(ArtworkStore.sniffImageMime(ByteArray(0)))
    }

    @Test
    fun artworkSha256IsDeterministicAndAccountIsolated() {
        val first = ArtworkStore.sha256("srv-1|user-a|movie-1|Primary|0|tag|320")
        val second = ArtworkStore.sha256("srv-1|user-a|movie-1|Primary|0|tag|320")
        val otherAccount = ArtworkStore.sha256("srv-1|user-b|movie-1|Primary|0|tag|320")
        assertEquals(first, second)
        assertNotEquals(first, otherAccount)
        assertEquals(64, first.length)
    }

    @Test
    fun localMediaFilenameNormalizationStripsExtensionAndPunctuation() {
        assertEquals("the matrix 1999 1080p", LocalMediaIndexer.normalize("The.Matrix.1999.1080p.mkv"))
        assertEquals("test show s01e02", LocalMediaIndexer.normalize("Test_Show_S01E02.mp4"))
        assertEquals("", LocalMediaIndexer.normalize("   "))
    }

    @Test
    fun structuredDatabaseSchemaContainsAllRequiredTables() {
        val schema = LauncherDatabase.SCHEMA.joinToString("\n")
        for (table in listOf(
            "libraries", "items", "continue_watching", "playback_state", "pending_playback",
            "local_directories", "local_files", "local_mappings", "artwork_entries", "sync_meta",
            "smart_chapters", "smart_chapter_analysis"
        )) {
            assertNotNull("missing table $table", schema.takeIf { it.contains("CREATE TABLE IF NOT EXISTS $table") })
        }
        assertEquals(2, LauncherDatabase.DATABASE_VERSION)
        assertEquals("launcher.db", LauncherDatabase.DATABASE_NAME)
        assertFalse(schema.contains("CREATE TABLE IF NOT EXISTS credentials"))
    }
}
