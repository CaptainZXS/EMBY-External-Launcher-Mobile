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
        assertEquals(3, ServerDatabase.SCHEMA_VERSION)
        assertTrue(ServerDatabase.MIGRATION_V2.contains("CREATE TABLE IF NOT EXISTS user_item_data"))
        assertTrue(ServerDatabase.MIGRATION_V2.contains("position_seconds REAL NOT NULL DEFAULT 0"))
        assertTrue(ServerDatabase.MIGRATION_V3.contains("metadata_enabled"))
        assertTrue(ServerDatabase.MIGRATION_V3.contains("artwork_storage"))
        assertTrue(ServerDatabase.MIGRATION_V3.contains("new_items"))
        assertTrue(ServerDatabase.REQUIRED_TABLES.contains("users"))
        assertTrue(ServerDatabase.REQUIRED_TABLES.contains("user_item_data"))
    }

    @Test
    fun migrationsAreExecutedOneStatementAtATime() {
        // Android SQLiteDatabase.execSQL() only runs the first statement of a
        // multi-statement string. Each migration entry must be a single statement
        // and the users table must have its own standalone statement.
        val all = ServerDatabase.MIGRATION_V1_STATEMENTS + ServerDatabase.MIGRATION_V2_STATEMENTS
        for (statement in all) {
            assertFalse("Multi-statement migration entry: $statement", statement.contains(";"))
        }
        val usersStatement = ServerDatabase.MIGRATION_V1_STATEMENTS
            .firstOrNull { it.contains("CREATE TABLE IF NOT EXISTS users") }
        assertTrue("users table statement missing", usersStatement != null)
        assertTrue(usersStatement!!.contains("password_hash TEXT NOT NULL"))
        assertEquals(
            ServerDatabase.REQUIRED_TABLES.size,
            (ServerDatabase.MIGRATION_V1_STATEMENTS + ServerDatabase.MIGRATION_V2_STATEMENTS)
                .count { it.contains("CREATE TABLE IF NOT EXISTS") }
        )
        for ((table, column, _) in ServerDatabase.MIGRATION_V3_COLUMNS) {
            assertTrue(
                "Missing v3 column $table.$column",
                ServerDatabase.MIGRATION_V3_STATEMENTS.any { it.contains("$table") && it.contains(column) }
            )
        }
    }

    @Test
    fun librarySettingsRoundTripInJsonAndModel() {
        val lib = LibraryDto(
            id = "lib1", name = "Shows", type = "tvshows", folderIds = listOf("f1", "f2"),
            metadataEnabled = false, scanEnabled = true, artworkEnabled = false, artworkStorage = "none"
        )
        val restored = ServerJson.fromJson(ServerJson.toJson(lib), LibraryDto::class.java)
        assertEquals(lib, restored)
        val legacy = ServerJson.fromJson(
            """{"id":"old","name":"Old","type":"movies","folderIds":[]}""",
            LibraryDto::class.java
        )
        assertTrue(legacy!!.metadataEnabled && legacy.scanEnabled && legacy.artworkEnabled)
        assertEquals("server", legacy.artworkStorage)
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
    fun queryTokensOnlyAllowedForMediaAndArtworkElements() {
        assertTrue(StandaloneServerHost.allowsQueryToken("/api/v1/items/abc/stream"))
        assertTrue(StandaloneServerHost.allowsQueryToken("/api/v1/items/abc/artwork"))
        assertTrue(StandaloneServerHost.allowsQueryToken("/Videos/abc/stream.mp4"))
        assertTrue(StandaloneServerHost.allowsQueryToken("/Items/abc/Images/Primary"))
        assertFalse(StandaloneServerHost.allowsQueryToken("/api/v1/libraries"))
        assertFalse(StandaloneServerHost.allowsQueryToken("/api/v1/folders"))
        assertFalse(StandaloneServerHost.allowsQueryToken("/api/v1/auth/me"))
        val request = StandaloneServerHost.HttpRequest(
            method = "GET",
            path = "/api/v1/libraries",
            query = mapOf("token" to "secret-token", "api_key" to "secret-key"),
            headers = emptyMap(),
            body = ByteArray(0)
        )
        assertEquals("", request.token())
        assertEquals("secret-token", request.token(allowQuery = true))
        val headerRequest = StandaloneServerHost.HttpRequest(
            method = "GET",
            path = "/api/v1/libraries",
            query = emptyMap(),
            headers = mapOf("Authorization" to "Bearer header-token"),
            body = ByteArray(0)
        )
        assertEquals("header-token", headerRequest.token())
    }

    @Test
    fun folderRequestCarriesDisplayNameAndReference() {
        val request = FolderRequest("Movies", "content://tree/primary%3AMovies", "saf")
        val restored = ServerJson.fromJson(ServerJson.toJson(request), FolderRequest::class.java)
        assertEquals(request, restored)
        val blankName = FolderRequest("", "content://tree/primary%3AMovies", "saf")
        val restoredBlank = ServerJson.fromJson(ServerJson.toJson(blankName), FolderRequest::class.java)
        assertEquals("", restoredBlank!!.name)
        assertEquals("content://tree/primary%3AMovies", restoredBlank.reference)
    }

    @Test
    fun artworkUses65PercentTimelineAnd50KBLimit() {
        assertEquals(0.65, ArtworkGenerator.TIMELINE_FRACTION, 0.0001)
        assertEquals(50 * 1024, ArtworkGenerator.MAX_ARTWORK_BYTES)
    }
}
