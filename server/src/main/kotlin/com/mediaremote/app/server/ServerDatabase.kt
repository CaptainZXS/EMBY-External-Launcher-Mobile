package com.mediaremote.app.server

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Portable, versioned SQLite store. Schema matches Windows ServerDatabase.cs
 * (see server/DATABASE_SCHEMA.md); database files are never copied across OSes.
 */
class ServerDatabase(context: Context, path: String) :
    SQLiteOpenHelper(context, path, null, SCHEMA_VERSION) {

    companion object {
        const val SCHEMA_VERSION = 3

        private const val CREATE_SCHEMA_VERSION =
            "CREATE TABLE IF NOT EXISTS schema_version (version INTEGER PRIMARY KEY, applied_at TEXT NOT NULL)"

        /**
         * Every statement is kept as a separate list entry. Android's
         * SQLiteDatabase.execSQL() compiles and runs only the first statement of
         * a multi-statement string, which previously created only `server_state`
         * (v1) and `user_item_data` (v2) and left `users` missing, causing
         * "no such table: users". Never pass a semicolon-separated script to
         * execSQL(); execute one statement at a time.
         */
        val MIGRATION_V1_STATEMENTS: List<String> = listOf(
            """CREATE TABLE IF NOT EXISTS server_state (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
)""",
            """CREATE TABLE IF NOT EXISTS users (
    id TEXT PRIMARY KEY,
    username TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    is_admin INTEGER NOT NULL DEFAULT 1,
    created_at TEXT NOT NULL
)""",
            """CREATE TABLE IF NOT EXISTS auth_tokens (
    token_hash TEXT PRIMARY KEY,
    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TEXT NOT NULL,
    expires_at TEXT NOT NULL
)""",
            """CREATE TABLE IF NOT EXISTS registered_folders (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    reference TEXT NOT NULL,
    kind TEXT NOT NULL,
    permission_granted INTEGER NOT NULL DEFAULT 1,
    available INTEGER NOT NULL DEFAULT 1,
    added_at TEXT NOT NULL,
    last_checked_at TEXT
)""",
            """CREATE TABLE IF NOT EXISTS libraries (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    type TEXT NOT NULL,
    created_at TEXT NOT NULL
)""",
            """CREATE TABLE IF NOT EXISTS library_folders (
    library_id TEXT NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
    folder_id TEXT NOT NULL REFERENCES registered_folders(id) ON DELETE CASCADE,
    PRIMARY KEY (library_id, folder_id)
)""",
            """CREATE TABLE IF NOT EXISTS media_items (
    id TEXT PRIMARY KEY,
    library_id TEXT NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
    folder_id TEXT NOT NULL REFERENCES registered_folders(id) ON DELETE CASCADE,
    title TEXT NOT NULL,
    original_file_name TEXT NOT NULL,
    file_path TEXT NOT NULL,
    file_reference TEXT NOT NULL,
    file_size INTEGER NOT NULL,
    media_type TEXT NOT NULL,
    container TEXT,
    duration_seconds REAL,
    width INTEGER,
    height INTEGER,
    frame_rate REAL,
    video_codec TEXT,
    audio_codec TEXT,
    bitrate INTEGER,
    audio_tracks_json TEXT,
    subtitle_tracks_json TEXT,
    date_modified TEXT,
    series_name TEXT,
    season_number INTEGER,
    episode_number INTEGER,
    artist TEXT,
    album TEXT,
    track_number INTEGER,
    metadata_provider TEXT NOT NULL DEFAULT 'none',
    metadata_updated_at TEXT,
    scan_signature TEXT NOT NULL,
    unavailable INTEGER NOT NULL DEFAULT 0,
    indexed_at TEXT NOT NULL
)""",
            "CREATE INDEX IF NOT EXISTS idx_media_library ON media_items(library_id)",
            "CREATE INDEX IF NOT EXISTS idx_media_signature ON media_items(scan_signature)",
            """CREATE TABLE IF NOT EXISTS artwork (
    id TEXT PRIMARY KEY,
    item_id TEXT NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
    variant TEXT NOT NULL,
    file_path TEXT NOT NULL,
    width INTEGER,
    height INTEGER,
    bytes INTEGER,
    source_position_seconds REAL,
    generated_at TEXT NOT NULL,
    UNIQUE (item_id, variant)
)""",
            """CREATE TABLE IF NOT EXISTS scans (
    id TEXT PRIMARY KEY,
    library_id TEXT NOT NULL,
    status TEXT NOT NULL,
    current_library TEXT NOT NULL DEFAULT '',
    files_discovered INTEGER NOT NULL DEFAULT 0,
    files_processed INTEGER NOT NULL DEFAULT 0,
    files_remaining INTEGER NOT NULL DEFAULT 0,
    errors INTEGER NOT NULL DEFAULT 0,
    error_details_json TEXT NOT NULL DEFAULT '[]',
    started_at TEXT NOT NULL,
    finished_at TEXT
)""",
            """CREATE TABLE IF NOT EXISTS artwork_jobs (
    id TEXT PRIMARY KEY,
    scope TEXT NOT NULL,
    target_id TEXT NOT NULL,
    status TEXT NOT NULL,
    total INTEGER NOT NULL DEFAULT 0,
    processed INTEGER NOT NULL DEFAULT 0,
    succeeded INTEGER NOT NULL DEFAULT 0,
    failed INTEGER NOT NULL DEFAULT 0,
    errors_json TEXT NOT NULL DEFAULT '[]',
    started_at TEXT NOT NULL,
    finished_at TEXT
)"""
        )

        val MIGRATION_V2_STATEMENTS: List<String> = listOf(
            """CREATE TABLE IF NOT EXISTS user_item_data (
    user_id TEXT NOT NULL,
    item_id TEXT NOT NULL,
    played INTEGER NOT NULL DEFAULT 0,
    favorite INTEGER NOT NULL DEFAULT 0,
    position_seconds REAL NOT NULL DEFAULT 0,
    updated_at TEXT NOT NULL,
    PRIMARY KEY (user_id, item_id)
)""",
            "CREATE INDEX IF NOT EXISTS idx_user_item_data_item ON user_item_data(item_id)"
        )

        /** v3 columns; checked with PRAGMA table_info before ALTER so it is idempotent. */
        val MIGRATION_V3_COLUMNS: List<Triple<String, String, String>> = listOf(
            Triple("libraries", "metadata_enabled", "INTEGER NOT NULL DEFAULT 1"),
            Triple("libraries", "scan_enabled", "INTEGER NOT NULL DEFAULT 1"),
            Triple("libraries", "artwork_enabled", "INTEGER NOT NULL DEFAULT 1"),
            Triple("libraries", "artwork_storage", "TEXT NOT NULL DEFAULT 'server'"),
            Triple("scans", "new_items", "INTEGER NOT NULL DEFAULT 0"),
            Triple("scans", "metadata_total", "INTEGER NOT NULL DEFAULT 0"),
            Triple("scans", "metadata_processed", "INTEGER NOT NULL DEFAULT 0")
        )

        val MIGRATION_V3_STATEMENTS: List<String> = MIGRATION_V3_COLUMNS.map { (table, column, definition) ->
            "ALTER TABLE $table ADD COLUMN $column $definition"
        }

        /** Legacy joined constants kept for documentation and contract tests. */
        val MIGRATION_V1: String = MIGRATION_V1_STATEMENTS.joinToString("\n;\n")
        val MIGRATION_V2: String = MIGRATION_V2_STATEMENTS.joinToString("\n;\n")
        val MIGRATION_V3: String = MIGRATION_V3_STATEMENTS.joinToString("\n;\n")

        val REQUIRED_TABLES: List<String> = listOf(
            "server_state", "users", "auth_tokens", "registered_folders", "libraries",
            "library_folders", "media_items", "artwork", "scans", "artwork_jobs", "user_item_data"
        )

        fun utcNow(): String = ServerTime.utcNow()
    }

    init {
        writableDatabase.execSQL("PRAGMA foreign_keys = ON;")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_SCHEMA_VERSION)
        applyStatements(db, MIGRATION_V1_STATEMENTS)
        applyStatements(db, MIGRATION_V2_STATEMENTS)
        ensureV3Columns(db)
        recordAppliedVersions(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (newVersion > SCHEMA_VERSION) throw IllegalStateException("Unsupported schema v$newVersion")
        // Re-run the idempotent base migrations first so an upgrade from a
        // partially created legacy database cannot fail on missing tables or
        // columns, then ensure the v3 columns and version rows exist.
        applyStatements(db, MIGRATION_V1_STATEMENTS)
        applyStatements(db, MIGRATION_V2_STATEMENTS)
        ensureV3Columns(db)
        recordAppliedVersions(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        ensureSchemaIntegrity(db)
    }

    private fun applyStatements(db: SQLiteDatabase, statements: List<String>) {
        for (statement in statements) db.execSQL(statement)
    }

    private fun ensureSchemaIntegrity(db: SQLiteDatabase) {
        db.execSQL(CREATE_SCHEMA_VERSION)
        if (!allRequiredTablesPresent(db)) {
            applyStatements(db, MIGRATION_V1_STATEMENTS)
            applyStatements(db, MIGRATION_V2_STATEMENTS)
        }
        ensureV3Columns(db)
        recordAppliedVersions(db)
        if (db.version < SCHEMA_VERSION) db.version = SCHEMA_VERSION
    }

    private fun allRequiredTablesPresent(db: SQLiteDatabase): Boolean {
        val present = HashSet<String>()
        db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c ->
            while (c.moveToNext()) present.add(c.getString(0))
        }
        return REQUIRED_TABLES.all { it in present }
    }

    private fun ensureV3Columns(db: SQLiteDatabase) {
        for ((table, column, definition) in MIGRATION_V3_COLUMNS) {
            if (!hasColumn(db, table, column)) {
                db.execSQL("ALTER TABLE $table ADD COLUMN $column $definition")
            }
        }
    }

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val nameIndex = c.getColumnIndex("name")
            while (c.moveToNext()) {
                if (nameIndex >= 0 && c.getString(nameIndex).equals(column, ignoreCase = true)) {
                    return true
                }
            }
        }
        return false
    }

    private fun recordAppliedVersions(db: SQLiteDatabase) {
        for (version in 1..SCHEMA_VERSION) {
            db.execSQL(
                "INSERT OR IGNORE INTO schema_version(version, applied_at) VALUES(?, ?)",
                arrayOf(version, utcNow())
            )
        }
    }

    /** Fails with a clear message before any query if a required table is missing. */
    fun verifySchema() {
        val db = writableDatabase
        val present = HashSet<String>()
        db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c ->
            while (c.moveToNext()) present.add(c.getString(0))
        }
        val missing = REQUIRED_TABLES.filter { it !in present }
        if (missing.isNotEmpty()) {
            throw IllegalStateException(
                "Server database schema is incomplete; missing table(s): ${missing.joinToString(", ")}"
            )
        }
        db.rawQuery("SELECT COUNT(*) FROM users", null).use { if (it.moveToFirst()) it.getInt(0) }
    }

    private fun str(c: Cursor, name: String): String = c.getString(c.getColumnIndexOrThrow(name))
    private fun nstr(c: Cursor, name: String): String? =
        c.takeIf { !it.isNull(c.getColumnIndexOrThrow(name)) }?.let { str(it, name) }
    private fun nint(c: Cursor, name: String): Int? =
        c.takeIf { !it.isNull(c.getColumnIndexOrThrow(name)) }?.getInt(c.getColumnIndexOrThrow(name))
    private fun nlong(c: Cursor, name: String): Long? =
        c.takeIf { !it.isNull(c.getColumnIndexOrThrow(name)) }?.getLong(c.getColumnIndexOrThrow(name))
    private fun ndouble(c: Cursor, name: String): Double? =
        c.takeIf { !it.isNull(c.getColumnIndexOrThrow(name)) }?.getDouble(c.getColumnIndexOrThrow(name))
    private fun boolInt(v: Boolean): Int = if (v) 1 else 0

    // ------------------------------------------------------------- server state

    @Synchronized fun setState(key: String, value: String) {
        writableDatabase.execSQL(
            "INSERT INTO server_state(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            arrayOf(key, value)
        )
    }

    fun getState(key: String): String? = readableDatabase.rawQuery(
        "SELECT value FROM server_state WHERE key = ?", arrayOf(key)
    ).use { if (it.moveToFirst()) str(it, "value") else null }

    // ------------------------------------------------------------------- users

    @Synchronized fun createAdmin(username: String, passwordHash: String): UserDto {
        val user = UserDto(ServerCrypto.newId(), username, true, utcNow())
        writableDatabase.execSQL(
            "INSERT INTO users(id, username, password_hash, is_admin, created_at) VALUES(?, ?, ?, 1, ?)",
            arrayOf(user.id, username, passwordHash, user.createdAt)
        )
        return user
    }

    fun findUser(username: String): UserDto? = readableDatabase.rawQuery(
        "SELECT id, username, is_admin, created_at FROM users WHERE username = ? COLLATE NOCASE",
        arrayOf(username)
    ).use { c -> if (c.moveToFirst()) UserDto(str(c, "id"), str(c, "username"), c.getInt(2) != 0, str(c, "created_at")) else null }

    fun findUserById(id: String): UserDto? = readableDatabase.rawQuery(
        "SELECT id, username, is_admin, created_at FROM users WHERE id = ?", arrayOf(id)
    ).use { c -> if (c.moveToFirst()) UserDto(str(c, "id"), str(c, "username"), c.getInt(2) != 0, str(c, "created_at")) else null }

    fun getPasswordHash(username: String): String? = readableDatabase.rawQuery(
        "SELECT password_hash FROM users WHERE username = ? COLLATE NOCASE", arrayOf(username)
    ).use { if (it.moveToFirst()) str(it, "password_hash") else null }

    fun countUsers(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM users", null)
        .use { if (it.moveToFirst()) it.getInt(0) else 0 }

    /** Issues an in-process-only admin token for the integrated control panel. */
    fun issueLocalAdminToken(tokenHash: String, expiresAtEpochMs: Long): String {
        val adminId = readableDatabase.rawQuery(
            "SELECT id FROM users WHERE is_admin = 1 ORDER BY created_at LIMIT 1", null
        ).use { c -> if (c.moveToFirst()) str(c, "id") else throw IllegalStateException("No administrator account exists.") }
        addToken(tokenHash, adminId, expiresAtEpochMs)
        return adminId
    }

    fun addToken(tokenHash: String, userId: String, expiresAtEpochMs: Long) {
        writableDatabase.execSQL(
            "INSERT INTO auth_tokens(token_hash, user_id, created_at, expires_at) VALUES(?, ?, ?, ?)",
            arrayOf(tokenHash, userId, utcNow(), ServerTime.isoFromEpochMs(expiresAtEpochMs))
        )
    }

    fun validateToken(tokenHash: String): UserDto? = readableDatabase.rawQuery(
        """SELECT u.id, u.username, u.is_admin, u.created_at FROM auth_tokens t
           JOIN users u ON u.id = t.user_id WHERE t.token_hash = ? AND t.expires_at > ?""",
        arrayOf(tokenHash, utcNow())
    ).use { c -> if (c.moveToFirst()) UserDto(str(c, "id"), str(c, "username"), c.getInt(2) != 0, str(c, "created_at")) else null }

    @Synchronized fun revokeToken(tokenHash: String) {
        writableDatabase.execSQL("DELETE FROM auth_tokens WHERE token_hash = ?", arrayOf(tokenHash))
    }

    // ----------------------------------------------------------------- folders

    fun getFolders(): List<RegisteredFolderDto> = readableDatabase.rawQuery(
        "SELECT * FROM registered_folders ORDER BY added_at", null
    ).use { readFolders(it) }

    fun getFolder(id: String): RegisteredFolderDto? = readableDatabase.rawQuery(
        "SELECT * FROM registered_folders WHERE id = ?", arrayOf(id)
    ).use { readFolders(it).firstOrNull() }

    private fun readFolders(c: Cursor): List<RegisteredFolderDto> {
        val result = mutableListOf<RegisteredFolderDto>()
        while (c.moveToNext()) result.add(
            RegisteredFolderDto(
                id = str(c, "id"),
                name = str(c, "name"),
                reference = str(c, "reference"),
                kind = str(c, "kind"),
                permissionGranted = c.getInt(c.getColumnIndexOrThrow("permission_granted")) != 0,
                available = c.getInt(c.getColumnIndexOrThrow("available")) != 0,
                addedAt = str(c, "added_at"),
                lastCheckedAt = nstr(c, "last_checked_at")
            )
        )
        return result
    }

    @Synchronized fun addFolder(name: String, reference: String, kind: String): RegisteredFolderDto {
        val folder = RegisteredFolderDto(ServerCrypto.newId(), name, reference, kind, true, true, utcNow())
        writableDatabase.execSQL(
            """INSERT INTO registered_folders(id, name, reference, kind, permission_granted, available, added_at)
               VALUES(?, ?, ?, ?, 1, 1, ?)""",
            arrayOf(folder.id, name, reference, kind, folder.addedAt)
        )
        return folder
    }

    @Synchronized fun updateFolderName(id: String, name: String): RegisteredFolderDto? {
        if (getFolder(id) == null) return null
        writableDatabase.execSQL(
            "UPDATE registered_folders SET name = ? WHERE id = ?", arrayOf(name, id)
        )
        return getFolder(id)
    }

    @Synchronized fun deleteFolder(id: String) {
        writableDatabase.execSQL("DELETE FROM registered_folders WHERE id = ?", arrayOf(id))
    }

    @Synchronized fun setFolderAvailability(id: String, available: Boolean) {
        writableDatabase.execSQL(
            "UPDATE registered_folders SET available = ?, last_checked_at = ? WHERE id = ?",
            arrayOf(boolInt(available), utcNow(), id)
        )
    }

    @Synchronized fun markFolderItemsUnavailable(folderId: String, unavailable: Boolean) {
        writableDatabase.execSQL(
            "UPDATE media_items SET unavailable = ? WHERE folder_id = ?",
            arrayOf(boolInt(unavailable), folderId)
        )
    }

    // ---------------------------------------------------------------- libraries

    fun getLibraries(): List<LibraryDto> {
        val map = LinkedHashMap<String, LibraryDto>()
        readableDatabase.rawQuery(
            """SELECT l.id, l.name, l.type, l.created_at, l.metadata_enabled, l.scan_enabled,
                      l.artwork_enabled, l.artwork_storage, lf.folder_id
               FROM libraries l LEFT JOIN library_folders lf ON lf.library_id = l.id ORDER BY l.created_at""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val id = str(c, "id")
                val lib = map.getOrPut(id) {
                    LibraryDto(
                        id = id,
                        name = str(c, "name"),
                        type = str(c, "type"),
                        folderIds = emptyList(),
                        createdAt = str(c, "created_at"),
                        metadataEnabled = c.getInt(c.getColumnIndexOrThrow("metadata_enabled")) != 0,
                        scanEnabled = c.getInt(c.getColumnIndexOrThrow("scan_enabled")) != 0,
                        artworkEnabled = c.getInt(c.getColumnIndexOrThrow("artwork_enabled")) != 0,
                        artworkStorage = str(c, "artwork_storage")
                    )
                }
                nstr(c, "folder_id")?.let { fid ->
                    if (fid !in lib.folderIds) map[id] = lib.copy(folderIds = lib.folderIds + fid)
                }
            }
        }
        return map.values.toList()
    }

    fun getLibrary(id: String): LibraryDto? = getLibraries().firstOrNull { it.id == id }

    @Synchronized fun addLibrary(
        name: String,
        type: String,
        folderIds: List<String>,
        metadataEnabled: Boolean = true,
        scanEnabled: Boolean = true,
        artworkEnabled: Boolean = true,
        artworkStorage: String = "server"
    ): LibraryDto {
        val lib = LibraryDto(
            id = ServerCrypto.newId(), name = name.trim(), type = type,
            folderIds = folderIds.distinct(), createdAt = utcNow(),
            metadataEnabled = metadataEnabled, scanEnabled = scanEnabled,
            artworkEnabled = artworkEnabled, artworkStorage = artworkStorage
        )
        writableDatabase.beginTransaction()
        try {
            writableDatabase.execSQL(
                """INSERT INTO libraries(id, name, type, created_at,
                       metadata_enabled, scan_enabled, artwork_enabled, artwork_storage)
                   VALUES(?, ?, ?, ?, ?, ?, ?, ?)""",
                arrayOf(
                    lib.id, lib.name, type, lib.createdAt, boolInt(metadataEnabled),
                    boolInt(scanEnabled), boolInt(artworkEnabled), artworkStorage
                )
            )
            folderIds.distinct().forEach { fid ->
                writableDatabase.execSQL(
                    "INSERT OR IGNORE INTO library_folders(library_id, folder_id) VALUES(?, ?)",
                    arrayOf(lib.id, fid)
                )
            }
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
        return lib
    }

    @Synchronized fun updateLibrary(
        id: String,
        name: String,
        type: String,
        folderIds: List<String>,
        metadataEnabled: Boolean = true,
        scanEnabled: Boolean = true,
        artworkEnabled: Boolean = true,
        artworkStorage: String = "server"
    ): LibraryDto? {
        if (getLibrary(id) == null) return null
        writableDatabase.beginTransaction()
        try {
            writableDatabase.execSQL(
                """UPDATE libraries SET name = ?, type = ?, metadata_enabled = ?, scan_enabled = ?,
                       artwork_enabled = ?, artwork_storage = ? WHERE id = ?""",
                arrayOf(
                    name, type, boolInt(metadataEnabled), boolInt(scanEnabled),
                    boolInt(artworkEnabled), artworkStorage, id
                )
            )
            writableDatabase.execSQL("DELETE FROM library_folders WHERE library_id = ?", arrayOf(id))
            folderIds.distinct().forEach { fid ->
                writableDatabase.execSQL(
                    "INSERT OR IGNORE INTO library_folders(library_id, folder_id) VALUES(?, ?)",
                    arrayOf(id, fid)
                )
            }
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
        return getLibrary(id)
    }

    @Synchronized fun deleteLibrary(id: String): Boolean =
        writableDatabase.delete("libraries", "id = ?", arrayOf(id)) > 0

    // ------------------------------------------------------------- media items

    private fun readMediaItems(c: Cursor): List<MediaItemDto> {
        val list = mutableListOf<MediaItemDto>()
        while (c.moveToNext()) {
            list.add(
                MediaItemDto(
                    id = str(c, "id"),
                    libraryId = str(c, "library_id"),
                    folderId = str(c, "folder_id"),
                    title = str(c, "title"),
                    originalFileName = str(c, "original_file_name"),
                    filePath = str(c, "file_path"),
                    fileReference = str(c, "file_reference"),
                    fileSize = c.getLong(c.getColumnIndexOrThrow("file_size")),
                    mediaType = str(c, "media_type"),
                    container = nstr(c, "container"),
                    durationSeconds = ndouble(c, "duration_seconds"),
                    width = nint(c, "width"),
                    height = nint(c, "height"),
                    frameRate = ndouble(c, "frame_rate"),
                    videoCodec = nstr(c, "video_codec"),
                    audioCodec = nstr(c, "audio_codec"),
                    bitrate = nlong(c, "bitrate"),
                    audioTracks = nstr(c, "audio_tracks_json")?.let { ServerJson.fromJson<List<TrackDto>>(it) },
                    subtitleTracks = nstr(c, "subtitle_tracks_json")?.let { ServerJson.fromJson<List<TrackDto>>(it) },
                    dateModified = nstr(c, "date_modified"),
                    seriesName = nstr(c, "series_name"),
                    seasonNumber = nint(c, "season_number"),
                    episodeNumber = nint(c, "episode_number"),
                    artist = nstr(c, "artist"),
                    album = nstr(c, "album"),
                    trackNumber = nint(c, "track_number"),
                    artworkLandscape = c.getInt(c.getColumnIndexOrThrow("has_land")) > 0,
                    artworkPortrait = c.getInt(c.getColumnIndexOrThrow("has_port")) > 0,
                    artworkSourcePositionSeconds = ndouble(c, "art_pos"),
                    metadataProvider = str(c, "metadata_provider"),
                    metadataUpdatedAt = nstr(c, "metadata_updated_at"),
                    scanSignature = str(c, "scan_signature"),
                    unavailable = c.getInt(c.getColumnIndexOrThrow("unavailable")) != 0
                )
            )
        }
        return list
    }

    private val mediaSelect = """
        SELECT m.*,
            (SELECT COUNT(*) FROM artwork a WHERE a.item_id = m.id AND a.variant = 'landscape') AS has_land,
            (SELECT COUNT(*) FROM artwork a WHERE a.item_id = m.id AND a.variant = 'portrait') AS has_port,
            (SELECT source_position_seconds FROM artwork a WHERE a.item_id = m.id LIMIT 1) AS art_pos
        FROM media_items m
    """

    fun getMediaItem(id: String): MediaItemDto? = readableDatabase.rawQuery(
        "$mediaSelect WHERE m.id = ?", arrayOf(id)
    ).use { readMediaItems(it).firstOrNull() }

    fun getMediaItems(
        libraryId: String? = null,
        mediaType: String? = null,
        search: String? = null,
        limit: Int = 500,
        offset: Int = 0
    ): List<MediaItemDto> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (!libraryId.isNullOrBlank()) { clauses.add("m.library_id = ?"); args.add(libraryId) }
        if (!mediaType.isNullOrBlank()) { clauses.add("m.media_type = ?"); args.add(mediaType) }
        if (!search.isNullOrBlank()) {
            clauses.add("(m.title LIKE ? OR m.original_file_name LIKE ? OR COALESCE(m.series_name,'') LIKE ? OR COALESCE(m.artist,'') LIKE ?)")
            val q = "%$search%"
            repeat(4) { args.add(q) }
        }
        val where = if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")
        args.add(limit.coerceIn(1, 5000).toString())
        args.add(offset.coerceAtLeast(0).toString())
        return readableDatabase.rawQuery(
            "$mediaSelect$where ORDER BY m.title COLLATE NOCASE LIMIT ? OFFSET ?", args.toTypedArray()
        ).use { readMediaItems(it) }
    }

    fun getLatestMediaItems(libraryId: String?, limit: Int): List<MediaItemDto> {
        val sql = "$mediaSelect" + (if (libraryId == null) "" else " WHERE m.library_id = ?") +
            " ORDER BY m.indexed_at DESC LIMIT ?"
        val args = if (libraryId == null) arrayOf(limit.coerceIn(1, 500).toString())
        else arrayOf(libraryId, limit.coerceIn(1, 500).toString())
        return readableDatabase.rawQuery(sql, args).use { readMediaItems(it) }
    }

    fun getResumeItems(userId: String, mediaType: String?, limit: Int): List<Pair<MediaItemDto, UserItemDataDto>> {
        val sql = """SELECT m.id FROM user_item_data d JOIN media_items m ON m.id = d.item_id
            WHERE d.user_id = ? AND d.position_seconds > 1 AND d.played = 0""" +
            (if (mediaType == null) "" else " AND m.media_type = ?") +
            " ORDER BY d.updated_at DESC LIMIT ?"
        val args = if (mediaType == null) arrayOf(userId, limit.coerceIn(1, 100).toString())
        else arrayOf(userId, mediaType, limit.coerceIn(1, 100).toString())
        val ids = mutableListOf<String>()
        readableDatabase.rawQuery(sql, args).use { c -> while (c.moveToNext()) ids.add(str(c, "id")) }
        return ids.mapNotNull { id -> dbItem(id)?.let { it to getUserItemData(userId, id) } }
    }

    private fun dbItem(id: String): MediaItemDto? = getMediaItem(id)

    fun countMediaItems(libraryId: String? = null): Int {
        val sql = if (libraryId.isNullOrBlank()) "SELECT COUNT(*) FROM media_items"
        else "SELECT COUNT(*) FROM media_items WHERE library_id = ?"
        val args = if (libraryId.isNullOrBlank()) null else arrayOf(libraryId)
        return readableDatabase.rawQuery(sql, args).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    @Synchronized fun upsertMediaItem(item: MediaItemDto) {
        writableDatabase.execSQL(
            """INSERT INTO media_items(
                id, library_id, folder_id, title, original_file_name, file_path, file_reference, file_size,
                media_type, container, duration_seconds, width, height, frame_rate, video_codec, audio_codec,
                bitrate, audio_tracks_json, subtitle_tracks_json, date_modified, series_name, season_number,
                episode_number, artist, album, track_number, metadata_provider, metadata_updated_at,
                scan_signature, unavailable, indexed_at)
               VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0,?)
               ON CONFLICT(id) DO UPDATE SET
                library_id=excluded.library_id, folder_id=excluded.folder_id, title=excluded.title,
                original_file_name=excluded.original_file_name, file_path=excluded.file_path,
                file_reference=excluded.file_reference, file_size=excluded.file_size, media_type=excluded.media_type,
                container=excluded.container, duration_seconds=excluded.duration_seconds, width=excluded.width,
                height=excluded.height, frame_rate=excluded.frame_rate, video_codec=excluded.video_codec,
                audio_codec=excluded.audio_codec, bitrate=excluded.bitrate,
                audio_tracks_json=excluded.audio_tracks_json, subtitle_tracks_json=excluded.subtitle_tracks_json,
                date_modified=excluded.date_modified, series_name=excluded.series_name,
                season_number=excluded.season_number, episode_number=excluded.episode_number,
                artist=excluded.artist, album=excluded.album, track_number=excluded.track_number,
                metadata_provider=excluded.metadata_provider, metadata_updated_at=excluded.metadata_updated_at,
                scan_signature=excluded.scan_signature, unavailable=0, indexed_at=excluded.indexed_at""",
            arrayOf(
                item.id, item.libraryId, item.folderId, item.title, item.originalFileName, item.filePath,
                item.fileReference, item.fileSize, item.mediaType, item.container, item.durationSeconds,
                item.width, item.height, item.frameRate, item.videoCodec, item.audioCodec, item.bitrate,
                item.audioTracks?.let { ServerJson.toJson(it) }, item.subtitleTracks?.let { ServerJson.toJson(it) },
                item.dateModified, item.seriesName, item.seasonNumber, item.episodeNumber,
                item.artist, item.album, item.trackNumber, item.metadataProvider, item.metadataUpdatedAt,
                item.scanSignature, utcNow()
            )
        )
    }

    fun getSignaturesForLibrary(libraryId: String): Set<String> = readableDatabase.rawQuery(
        "SELECT scan_signature FROM media_items WHERE library_id = ?", arrayOf(libraryId)
    ).use { c -> val s = HashSet<String>(); while (c.moveToNext()) s.add(str(c, "scan_signature")); s }

    @Synchronized fun markLibraryItemsMissing(libraryId: String, seen: Set<String>) {
        val missing = getSignaturesForLibrary(libraryId).filter { it !in seen }
        if (missing.isEmpty()) return
        writableDatabase.beginTransaction()
        try {
            missing.forEach { sig ->
                writableDatabase.execSQL(
                    "UPDATE media_items SET unavailable = 1 WHERE library_id = ? AND scan_signature = ?",
                    arrayOf(libraryId, sig)
                )
            }
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
    }

    // ---------------------------------------------------------- user item data

    fun getUserItemData(userId: String, itemId: String): UserItemDataDto = readableDatabase.rawQuery(
        "SELECT item_id, played, favorite, position_seconds, updated_at FROM user_item_data WHERE user_id = ? AND item_id = ?",
        arrayOf(userId, itemId)
    ).use { c ->
        if (c.moveToFirst()) UserItemDataDto(
            itemId = str(c, "item_id"),
            played = c.getInt(c.getColumnIndexOrThrow("played")) != 0,
            favorite = c.getInt(c.getColumnIndexOrThrow("favorite")) != 0,
            positionSeconds = c.getDouble(c.getColumnIndexOrThrow("position_seconds")),
            updatedAt = str(c, "updated_at")
        ) else UserItemDataDto(itemId = itemId)
    }

    fun getUserItemDataMap(userId: String): Map<String, UserItemDataDto> {
        val map = HashMap<String, UserItemDataDto>()
        readableDatabase.rawQuery(
            "SELECT item_id, played, favorite, position_seconds, updated_at FROM user_item_data WHERE user_id = ?",
            arrayOf(userId)
        ).use { c ->
            while (c.moveToNext()) {
                val data = UserItemDataDto(
                    itemId = str(c, "item_id"),
                    played = c.getInt(c.getColumnIndexOrThrow("played")) != 0,
                    favorite = c.getInt(c.getColumnIndexOrThrow("favorite")) != 0,
                    positionSeconds = c.getDouble(c.getColumnIndexOrThrow("position_seconds")),
                    updatedAt = str(c, "updated_at")
                )
                map[data.itemId] = data
            }
        }
        return map
    }

    @Synchronized fun upsertUserItemData(
        userId: String,
        itemId: String,
        positionSeconds: Double? = null,
        played: Boolean? = null,
        favorite: Boolean? = null
    ): UserItemDataDto {
        val current = getUserItemData(userId, itemId)
        positionSeconds?.let { current.positionSeconds = it.coerceAtLeast(0.0) }
        played?.let { current.played = it; if (it) current.positionSeconds = 0.0 }
        favorite?.let { current.favorite = it }
        current.updatedAt = utcNow()
        writableDatabase.execSQL(
            """INSERT INTO user_item_data(user_id, item_id, played, favorite, position_seconds, updated_at)
               VALUES(?,?,?,?,?,?)
               ON CONFLICT(user_id, item_id) DO UPDATE SET played=excluded.played, favorite=excluded.favorite,
                position_seconds=excluded.position_seconds, updated_at=excluded.updated_at""",
            arrayOf(userId, itemId, boolInt(current.played), boolInt(current.favorite), current.positionSeconds, current.updatedAt)
        )
        return current
    }

    // ---------------------------------------------------------------- artwork

    fun getArtwork(itemId: String, variant: String): ArtworkRecordDto? = readableDatabase.rawQuery(
        "SELECT * FROM artwork WHERE item_id = ? AND variant = ?", arrayOf(itemId, variant)
    ).use { c ->
        if (!c.moveToFirst()) null else ArtworkRecordDto(
            id = str(c, "id"), itemId = str(c, "item_id"), variant = str(c, "variant"),
            filePath = str(c, "file_path"), width = nint(c, "width"), height = nint(c, "height"),
            bytes = nlong(c, "bytes"), sourcePositionSeconds = ndouble(c, "source_position_seconds"),
            generatedAt = str(c, "generated_at")
        )
    }

    @Synchronized fun upsertArtwork(record: ArtworkRecordDto) {
        writableDatabase.execSQL(
            """INSERT INTO artwork(id, item_id, variant, file_path, width, height, bytes,
                source_position_seconds, generated_at) VALUES(?,?,?,?,?,?,?,?,?)
               ON CONFLICT(item_id, variant) DO UPDATE SET
                file_path=excluded.file_path, width=excluded.width, height=excluded.height,
                bytes=excluded.bytes, source_position_seconds=excluded.source_position_seconds,
                generated_at=excluded.generated_at""",
            arrayOf(
                record.id, record.itemId, record.variant, record.filePath, record.width,
                record.height, record.bytes, record.sourcePositionSeconds, record.generatedAt
            )
        )
    }

    // ----------------------------------------------------------- scans / jobs

    @Synchronized fun upsertScan(scan: ScanProgressDto) {
        writableDatabase.execSQL(
            """INSERT INTO scans(id, library_id, status, current_library, files_discovered, files_processed,
                files_remaining, new_items, metadata_total, metadata_processed, errors,
                error_details_json, started_at, finished_at)
               VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
               ON CONFLICT(id) DO UPDATE SET status=excluded.status, current_library=excluded.current_library,
                files_discovered=excluded.files_discovered, files_processed=excluded.files_processed,
                files_remaining=excluded.files_remaining, new_items=excluded.new_items,
                metadata_total=excluded.metadata_total, metadata_processed=excluded.metadata_processed,
                errors=excluded.errors, error_details_json=excluded.error_details_json,
                finished_at=excluded.finished_at""",
            arrayOf(
                scan.scanId, scan.libraryId, scan.status, scan.currentLibrary, scan.filesDiscovered,
                scan.filesProcessed, scan.filesRemaining, scan.newItems, scan.metadataTotal,
                scan.metadataProcessed, scan.errors, ServerJson.toJson(scan.errorDetails),
                scan.startedAt, scan.finishedAt
            )
        )
    }

    fun getScan(id: String): ScanProgressDto? = readableDatabase.rawQuery(
        "SELECT * FROM scans WHERE id = ?", arrayOf(id)
    ).use { readScans(it).firstOrNull() }

    fun getScans(): List<ScanProgressDto> = readableDatabase.rawQuery(
        "SELECT * FROM scans ORDER BY started_at DESC LIMIT 50", null
    ).use { readScans(it) }

    private fun readScans(c: Cursor): List<ScanProgressDto> {
        val list = mutableListOf<ScanProgressDto>()
        while (c.moveToNext()) {
            val status = str(c, "status")
            val errors = nstr(c, "error_details_json")?.let { ServerJson.fromJson<List<String>>(it) }?.toMutableList()
                ?: mutableListOf()
            list.add(
                ScanProgressDto(
                    scanId = str(c, "id"), libraryId = str(c, "library_id"), status = status,
                    currentLibrary = str(c, "current_library"),
                    filesDiscovered = c.getInt(c.getColumnIndexOrThrow("files_discovered")),
                    filesProcessed = c.getInt(c.getColumnIndexOrThrow("files_processed")),
                    filesRemaining = c.getInt(c.getColumnIndexOrThrow("files_remaining")),
                    newItems = c.getInt(c.getColumnIndexOrThrow("new_items")),
                    metadataTotal = c.getInt(c.getColumnIndexOrThrow("metadata_total")),
                    metadataProcessed = c.getInt(c.getColumnIndexOrThrow("metadata_processed")),
                    errors = c.getInt(c.getColumnIndexOrThrow("errors")),
                    errorDetails = errors,
                    completed = status in setOf("completed", "completed_with_errors", "failed"),
                    startedAt = str(c, "started_at"), finishedAt = nstr(c, "finished_at")
                )
            )
        }
        return list
    }

    @Synchronized fun upsertArtworkJob(job: ArtworkJobDto) {
        writableDatabase.execSQL(
            """INSERT INTO artwork_jobs(id, scope, target_id, status, total, processed, succeeded, failed,
                errors_json, started_at, finished_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)
               ON CONFLICT(id) DO UPDATE SET status=excluded.status, processed=excluded.processed,
                succeeded=excluded.succeeded, failed=excluded.failed, errors_json=excluded.errors_json,
                finished_at=excluded.finished_at""",
            arrayOf(
                job.jobId, job.scope, job.targetId, job.status, job.total, job.processed,
                job.succeeded, job.failed, ServerJson.toJson(job.errors), utcNow(),
                if (job.completed) utcNow() else null
            )
        )
    }

    fun getArtworkJob(id: String): ArtworkJobDto? = readableDatabase.rawQuery(
        "SELECT * FROM artwork_jobs WHERE id = ?", arrayOf(id)
    ).use { c ->
        if (!c.moveToFirst()) null else readArtworkJob(c)
    }

    fun getArtworkJobs(): List<ArtworkJobDto> = readableDatabase.rawQuery(
        "SELECT * FROM artwork_jobs ORDER BY started_at DESC LIMIT 50", null
    ).use { c ->
        val list = mutableListOf<ArtworkJobDto>()
        while (c.moveToNext()) list.add(readArtworkJob(c))
        list
    }

    private fun readArtworkJob(c: Cursor): ArtworkJobDto {
        val status = str(c, "status")
        return ArtworkJobDto(
            jobId = str(c, "id"), scope = str(c, "scope"), targetId = str(c, "target_id"),
            status = status, total = c.getInt(c.getColumnIndexOrThrow("total")),
            processed = c.getInt(c.getColumnIndexOrThrow("processed")),
            succeeded = c.getInt(c.getColumnIndexOrThrow("succeeded")),
            failed = c.getInt(c.getColumnIndexOrThrow("failed")),
            errors = nstr(c, "errors_json")?.let { ServerJson.fromJson<List<String>>(it) }?.toMutableList()
                ?: mutableListOf(),
            completed = status in setOf("completed", "completed_with_errors", "failed")
        )
    }

    fun countArtwork(): ArtworkSummaryDto = readableDatabase.rawQuery(
        """SELECT COUNT(*),
                  COALESCE(SUM(CASE WHEN variant = 'landscape' THEN 1 ELSE 0 END), 0),
                  COALESCE(SUM(CASE WHEN variant = 'portrait' THEN 1 ELSE 0 END), 0)
           FROM artwork""", null
    ).use { c ->
        if (!c.moveToFirst()) ArtworkSummaryDto() else ArtworkSummaryDto(
            total = c.getInt(0), landscape = c.getInt(1), portrait = c.getInt(2)
        )
    }
}
