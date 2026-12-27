package com.mediaremote.app.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress

/** Pure-JVM checks for the Android standalone server contract foundations. */
class ServerContractTest {

    @Test
    fun passwordHashingUsesPerUserSaltAndPbkdf2() {
        val hash1 = ServerCrypto.hashPassword("Str0ngPass!")
        val hash2 = ServerCrypto.hashPassword("Str0ngPass!")
        assertTrue(hash1.startsWith("pbkdf2_sha256\$210000\$"))
        assertFalse(hash1 == hash2)
        assertTrue(ServerCrypto.verifyPassword("Str0ngPass!", hash1))
        assertTrue(ServerCrypto.verifyPassword("Str0ngPass!", hash2))
        assertFalse(ServerCrypto.verifyPassword("wrong", hash1))
        assertFalse(ServerCrypto.verifyPassword("Str0ngPass!", "not-a-valid-hash"))
    }

    @Test
    fun tokensAreOpaqueAndHashed() {
        val a = ServerCrypto.newToken()
        val b = ServerCrypto.newToken()
        assertFalse(a == b)
        assertTrue(a.length >= 40)
        assertTrue(ServerCrypto.sha256Base64Url(a).length >= 40)
    }

    @Test
    fun lanGuardRejectsPublicAndAllowsPrivate() {
        assertFalse(NetworkGuard.isLocalNetwork(InetAddress.getByName("8.8.8.8")))
        assertFalse(NetworkGuard.isLocalNetwork(InetAddress.getByName("1.1.1.1")))
        assertTrue(NetworkGuard.isLocalNetwork(InetAddress.getByName("192.168.1.20")))
        assertTrue(NetworkGuard.isLocalNetwork(InetAddress.getByName("10.0.0.5")))
        assertTrue(NetworkGuard.isLocalNetwork(InetAddress.getByName("172.16.0.1")))
        assertTrue(NetworkGuard.isLocalNetwork(InetAddress.getByName("127.0.0.1")))
    }

    @Test
    fun configPersistsIdentityAndRestores() {
        val file = File(System.getProperty("java.io.tmpdir"), "server-config-test-${System.nanoTime()}.json")
        val config = ServerConfig(
            serverId = "abc123", serverName = "Android Den", port = 8123, initialized = true
        )
        ServerConfigStore.save(file, config)
        val restored = ServerConfigStore.load(file)
        assertEquals("abc123", restored.serverId)
        assertEquals("Android Den", restored.serverName)
        assertEquals(8123, restored.port)
        assertTrue(restored.initialized)
        assertEquals("android", restored.platform)
        file.delete()
    }

    @Test
    fun mediaClassificationAndTvHierarchy() {
        assertTrue(MediaNames.isSupported("MP4"))
        assertTrue(MediaNames.isSupported("mkv"))
        assertTrue(MediaNames.isSupported("mp3"))
        assertFalse(MediaNames.isSupported("txt"))
        assertEquals("video", MediaNames.mediaTypeFor("mkv"))
        assertEquals("audio", MediaNames.mediaTypeFor("flac"))

        val item = MediaItemDto(title = "Demo.Show.S01E02.mp4", originalFileName = "Demo.Show.S01E02.mp4")
        MediaNames.applyHierarchy(item, "Demo.Show/Season 1/Demo.Show.S01E02.mp4", "tvshows", null, null, null)
        assertEquals("Demo.Show", item.seriesName)
        assertEquals(1, item.seasonNumber)
        assertEquals(2, item.episodeNumber)

        val song = MediaItemDto(title = "Track01.mp3", originalFileName = "Track01.mp3")
        MediaNames.applyHierarchy(song, "Artist/Album/Track01.mp3", "music", "Song Title", "Artist", "Album")
        assertEquals("Song Title", song.title)
        assertEquals("Artist", song.artist)
        assertEquals("Album", song.album)
    }

    @Test
    fun portableSchemaHasAllContractTables() {
        val sql = ServerDatabase.MIGRATION_V1
        for (table in listOf(
            "server_state", "users", "auth_tokens", "registered_folders", "libraries",
            "library_folders", "media_items", "artwork", "scans", "artwork_jobs"
        )) {
            assertTrue("Missing table $table", sql.contains("CREATE TABLE IF NOT EXISTS $table"))
        }
        assertTrue(sql.contains("scan_signature TEXT NOT NULL"))
        assertTrue(sql.contains("password_hash TEXT NOT NULL"))
        assertEquals(2, ServerDatabase.SCHEMA_VERSION)
        assertTrue(ServerDatabase.MIGRATION_V2.contains("CREATE TABLE IF NOT EXISTS user_item_data"))
        assertTrue(ServerDatabase.MIGRATION_V2.contains("position_seconds REAL NOT NULL DEFAULT 0"))
    }

    @Test
    fun serverIdentityDistinguishesStandaloneFromEmby() {
        val standalone = com.mediaremote.app.EmbyServerInfo.fromJson(org.json.JSONObject()
            .put("Id", "standalone-id")
            .put("ServerName", "Standalone")
            .put("Version", "1.0.0")
            .put("ProductName", "Standalone Media Server")
            .put("ServerType", "standalone")
            .put("Platform", "windows"))
        assertTrue(standalone != null && standalone.isStandalone && standalone.platform == "windows")
        assertTrue(standalone!!.serverTypeLabel.contains("Standalone"))

        val emby = com.mediaremote.app.EmbyServerInfo.fromJson(org.json.JSONObject()
            .put("Id", "emby-id")
            .put("ServerName", "Home Emby")
            .put("Version", "4.10.2.0"))
        assertTrue(emby != null && !emby.isStandalone)
        assertEquals("Emby Server", emby!!.serverTypeLabel)

        val profile = com.mediaremote.app.EmbyProfile.fromJson(org.json.JSONObject()
            .put("key", "k").put("serverUrl", "http://192.168.1.5:8098")
            .put("serverName", "Standalone").put("serverId", "standalone-id")
            .put("serverVersion", "1.0.0").put("userId", "u").put("userName", "admin")
            .put("isStandalone", true))
        assertTrue(profile.isStandalone)
        assertEquals("Standalone Server", profile.serverTypeLabel)
    }

    @Test
    fun browserUiUsesSameApiContract() {
        assertTrue(BrowserWebUi.Js.contains("/api/v1/auth/login"))
        assertTrue(BrowserWebUi.Js.contains("/api/v1/libraries"))
        assertTrue(BrowserWebUi.Js.contains("/api/v1/items/"))
        assertTrue(BrowserWebUi.Js.contains("artwork"))
        assertTrue(BrowserWebUi.Html.contains("/web/app.js"))
    }

    @Test
    fun artworkUses65PercentTimelineAnd50KBLimit() {
        assertEquals(0.65, ArtworkGenerator.TIMELINE_FRACTION, 0.0001)
        assertEquals(50 * 1024, ArtworkGenerator.MAX_ARTWORK_BYTES)
    }
}
