package com.mediaremote.app

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import java.io.File

/**
 * Single centralized SQLite database (`database/launcher.db`) for the Android
 * launcher: Emby library/item metadata cache, Continue Watching, local
 * playback state, pending playback reports, SAF local media index/mappings,
 * artwork index and sync metadata. Accounts are always isolated by
 * `account_key = serverId|userId`.
 *
 * The database is stored in the private application database directory and is
 * backed up to filesDir/backups before schema migrations or corruption
 * recovery. Corrupted databases are never silently deleted in place.
 */
class LauncherDatabase(private val context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION, SafeErrorHandler()) {

    @Volatile
    var lastError: String = ""
        private set

    private val appContext = context.applicationContext

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        try {
            db.enableWriteAheadLogging()
        } catch (_: Exception) { }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.beginTransaction()
        try {
            for (sql in SCHEMA) db.execSQL(sql)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Preserve a known-good/previous copy before any migration.
        backupDatabaseFile("pre-upgrade-v$oldVersion")
        if (oldVersion < 2) {
            // Additive v2 migration: application-owned Smart Chapters + analysis cache.
            for (sql in SMART_CHAPTERS_SCHEMA) db.execSQL(sql)
        }
    }

    fun backupDatabaseFile(tag: String): File? {
        return try {
            val source = appContext.getDatabasePath(DATABASE_NAME)
            if (!source.exists()) return null
            val dir = File(appContext.filesDir, "backups").apply { mkdirs() }
            val target = File(dir, "launcher-$tag-${System.currentTimeMillis()}.db")
            source.copyTo(target, overwrite = true)
            target
        } catch (_: Exception) {
            null
        }
    }

    /** Opens the database safely; on corruption preserves a backup copy and reports the exact error. */
    fun openWritableSafe(): SQLiteDatabase? {
        return try {
            writableDatabase
        } catch (e: SQLiteDatabaseCorruptException) {
            handleCorruption(e)
            try { writableDatabase } catch (_: Exception) { null }
        } catch (e: SQLiteException) {
            val text = e.message.orEmpty()
            lastError = text
            if (text.contains("malformed", true) || text.contains("corrupt", true)) {
                handleCorruption(e)
                try { writableDatabase } catch (_: Exception) { null }
            } else {
                Log.w(TAG, "Database open failed: $text")
                null
            }
        } catch (e: Exception) {
            lastError = e.message.orEmpty()
            Log.w(TAG, "Database open failed: ${e.message.orEmpty()}")
            null
        }
    }

    private fun handleCorruption(error: Exception) {
        val message = error.message.orEmpty()
        lastError = "Database corruption detected; a backup copy was preserved. $message"
        Log.e(TAG, lastError)
        backupDatabaseFile("corrupt")
        // Release the cached SQLiteOpenHelper connection before moving files;
        // otherwise the retry below reuses the old fd/inode and replays stale WAL.
        closeSafe()
        // Preserve the corrupt database and its WAL/SHM siblings (never silently delete).
        try {
            val source = appContext.getDatabasePath(DATABASE_NAME)
            val stamp = System.currentTimeMillis()
            val dir = File(appContext.filesDir, "backups").apply { mkdirs() }
            for (suffix in listOf("", "-wal", "-shm")) {
                val file = File(source.parentFile, "$DATABASE_NAME$suffix")
                if (!file.exists()) continue
                try {
                    file.copyTo(File(dir, "launcher-corrupt-original-$stamp$suffix"), overwrite = true)
                    file.renameTo(File(file.parentFile, "$DATABASE_NAME.corrupt-$stamp$suffix"))
                } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
    }

    fun closeSafe() {
        try { close() } catch (_: Exception) { }
    }

    private class SafeErrorHandler : DatabaseErrorHandler {
        override fun onCorruption(dbObj: SQLiteDatabase) {
            // Do not let SQLiteOpenHelper silently delete the database file.
            Log.e(TAG, "SQLite corruption callback; preserving existing database file")
        }
    }

    companion object {
        const val DATABASE_NAME = "launcher.db"
        const val DATABASE_VERSION = 2
        const val TAG = "LauncherDatabase"

        val SMART_CHAPTERS_SCHEMA = listOf(
            """CREATE TABLE IF NOT EXISTS smart_chapters (
                account_key TEXT NOT NULL,
                item_id TEXT NOT NULL,
                chapter_id TEXT NOT NULL,
                start_ms INTEGER NOT NULL,
                end_ms INTEGER,
                title TEXT NOT NULL,
                category TEXT NOT NULL,
                confidence REAL DEFAULT 0,
                source TEXT NOT NULL DEFAULT 'auto',
                user_edited INTEGER DEFAULT 0,
                analysis_version INTEGER NOT NULL,
                created_at INTEGER,
                updated_at INTEGER,
                PRIMARY KEY(account_key, chapter_id)
            )""",
            "CREATE INDEX IF NOT EXISTS idx_smart_chapters_item ON smart_chapters(account_key, item_id, start_ms)",
            """CREATE TABLE IF NOT EXISTS smart_chapter_analysis (
                account_key TEXT NOT NULL,
                item_id TEXT NOT NULL,
                status TEXT NOT NULL,
                settings_hash TEXT,
                analysis_version INTEGER DEFAULT 0,
                processed_ms INTEGER DEFAULT 0,
                duration_ms INTEGER DEFAULT 0,
                error TEXT,
                updated_at INTEGER,
                PRIMARY KEY(account_key, item_id)
            )"""
        )

        val SCHEMA = listOf(
            """CREATE TABLE IF NOT EXISTS libraries (
                account_key TEXT NOT NULL,
                server_id TEXT,
                user_id TEXT,
                library_id TEXT NOT NULL,
                name TEXT,
                collection_type TEXT,
                type TEXT,
                child_count INTEGER DEFAULT 0,
                artwork_tag TEXT,
                raw_json TEXT,
                updated_at INTEGER,
                PRIMARY KEY(account_key, library_id)
            )""",
            """CREATE TABLE IF NOT EXISTS items (
                account_key TEXT NOT NULL,
                server_id TEXT,
                user_id TEXT,
                item_id TEXT NOT NULL,
                parent_id TEXT,
                library_id TEXT,
                name TEXT,
                original_title TEXT,
                original_filename TEXT,
                overview_cipher TEXT,
                release_date TEXT,
                year INTEGER,
                runtime_ticks INTEGER,
                genres TEXT,
                rating REAL,
                media_type TEXT,
                item_type TEXT,
                collection_type TEXT,
                series_id TEXT,
                series_name TEXT,
                season_id TEXT,
                season_number INTEGER,
                episode_number INTEGER,
                child_count INTEGER DEFAULT 0,
                is_folder INTEGER DEFAULT 0,
                playable INTEGER DEFAULT 1,
                image_tags TEXT,
                raw_cipher TEXT,
                watched INTEGER DEFAULT 0,
                playback_position_ticks INTEGER DEFAULT 0,
                last_played_at INTEGER DEFAULT 0,
                resume_ticks INTEGER DEFAULT 0,
                updated_at INTEGER,
                PRIMARY KEY(account_key, item_id)
            )""",
            "CREATE INDEX IF NOT EXISTS idx_items_parent ON items(account_key, parent_id)",
            "CREATE INDEX IF NOT EXISTS idx_items_name ON items(account_key, name)",
            "CREATE INDEX IF NOT EXISTS idx_items_series ON items(account_key, series_id, season_number, episode_number)",
            """CREATE TABLE IF NOT EXISTS continue_watching (
                account_key TEXT NOT NULL,
                item_id TEXT NOT NULL,
                position_ticks INTEGER DEFAULT 0,
                runtime_ticks INTEGER DEFAULT 0,
                percent REAL DEFAULT 0,
                last_played_at INTEGER DEFAULT 0,
                watched INTEGER DEFAULT 0,
                series_id TEXT,
                series_name TEXT,
                season_number INTEGER,
                episode_number INTEGER,
                source TEXT,
                updated_at INTEGER,
                PRIMARY KEY(account_key, item_id)
            )""",
            """CREATE TABLE IF NOT EXISTS playback_state (
                account_key TEXT NOT NULL,
                item_id TEXT NOT NULL,
                position_ticks INTEGER DEFAULT 0,
                runtime_ticks INTEGER DEFAULT 0,
                last_played_at INTEGER DEFAULT 0,
                completed INTEGER DEFAULT 0,
                local_position_ticks INTEGER DEFAULT 0,
                pending INTEGER DEFAULT 0,
                updated_at INTEGER,
                PRIMARY KEY(account_key, item_id)
            )""",
            """CREATE TABLE IF NOT EXISTS pending_playback (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                account_key TEXT NOT NULL,
                server_id TEXT,
                user_id TEXT,
                item_id TEXT NOT NULL,
                action TEXT NOT NULL,
                endpoint TEXT NOT NULL,
                payload TEXT NOT NULL,
                position_ticks INTEGER DEFAULT 0,
                runtime_ticks INTEGER DEFAULT 0,
                created_at INTEGER,
                attempts INTEGER DEFAULT 0,
                last_attempt_at INTEGER DEFAULT 0,
                last_error TEXT
            )""",
            "CREATE INDEX IF NOT EXISTS idx_pending_account ON pending_playback(account_key, id)",
            "CREATE INDEX IF NOT EXISTS idx_pending_item ON pending_playback(account_key, item_id, action)",
            """CREATE TABLE IF NOT EXISTS local_directories (
                tree_uri TEXT PRIMARY KEY,
                display_name TEXT,
                added_at INTEGER,
                last_scan_at INTEGER DEFAULT 0,
                accessible INTEGER DEFAULT 1,
                last_error TEXT,
                indexed_count INTEGER DEFAULT 0
            )""",
            """CREATE TABLE IF NOT EXISTS local_files (
                file_uri TEXT PRIMARY KEY,
                tree_uri TEXT NOT NULL,
                document_id TEXT,
                display_name TEXT,
                relative_path_cipher TEXT,
                mime TEXT,
                size INTEGER DEFAULT 0,
                last_modified INTEGER DEFAULT 0,
                media_type TEXT,
                title_guess TEXT,
                year_guess INTEGER DEFAULT 0,
                season_guess INTEGER DEFAULT 0,
                episode_guess INTEGER DEFAULT 0,
                indexed_at INTEGER
            )""",
            "CREATE INDEX IF NOT EXISTS idx_local_files_tree ON local_files(tree_uri)",
            """CREATE TABLE IF NOT EXISTS local_mappings (
                account_key TEXT NOT NULL,
                item_id TEXT NOT NULL,
                local_file_uri TEXT NOT NULL,
                match_method TEXT,
                verified INTEGER DEFAULT 0,
                confidence REAL DEFAULT 0,
                updated_at INTEGER,
                PRIMARY KEY(account_key, item_id)
            )""",
            "CREATE INDEX IF NOT EXISTS idx_local_mappings_file ON local_mappings(local_file_uri)",
            """CREATE TABLE IF NOT EXISTS artwork_entries (
                account_key TEXT NOT NULL,
                cache_key TEXT PRIMARY KEY,
                item_id TEXT,
                artwork_type TEXT,
                tag TEXT,
                width INTEGER DEFAULT 0,
                file_path TEXT,
                bytes INTEGER DEFAULT 0,
                updated_at INTEGER
            )""",
            """CREATE TABLE IF NOT EXISTS sync_meta (
                key TEXT PRIMARY KEY,
                value TEXT,
                updated_at INTEGER
            )"""
        ) + SMART_CHAPTERS_SCHEMA
    }
}
