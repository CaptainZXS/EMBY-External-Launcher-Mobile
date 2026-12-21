package com.mediaremote.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Persistent index for the Shorts detection pipeline.
 *
 * The index stores real Emby video metadata plus the latest classification
 * result keyed by stable Emby item IDs. Library memberships are tracked
 * separately so an item that belongs to multiple libraries is never duplicated
 * and is only removed once no synced library still contains it.
 */
interface ShortsIndexStore {
    /** Lightweight classification cache keyed by Emby item id. */
    fun classificationCache(): Map<String, ShortsCachedClassification>

    /** All indexed video entries (both Shorts and non-Shorts, for classification updates). */
    fun entries(): List<ShortsIndexEntry>

    fun readMeta(): Map<String, String>

    fun putMeta(values: Map<String, String>)

    /**
     * Atomically persist one scanned page of entries and attach each item to
     * the library currently being synchronized.
     */
    fun upsertPage(entries: List<ShortsIndexEntry>, libraryId: String, libraryName: String)

    /**
     * Called only after every page of a library was listed successfully.
     * Removes library memberships for items no longer returned by the server
     * and cleans up item rows that no longer belong to any library.
     */
    fun completeLibrary(libraryId: String, seenItemIds: Set<String>)

    /** Remove the full index and metadata (used for account/server changes). */
    fun deleteAll()

    fun close()
}

/** SQLite-backed persistent Shorts index stored in the app's private database. */
class SqliteShortsIndexStore(context: Context) : ShortsIndexStore {
    private val helper = Helper(context.applicationContext)

    @Synchronized
    override fun classificationCache(): Map<String, ShortsCachedClassification> {
        val result = mutableMapOf<String, ShortsCachedClassification>()
        val db = helper.readableDatabase
        db.query(
            TABLE_ITEMS,
            arrayOf(
                COL_ITEM_ID, COL_SOURCE_FINGERPRINT, COL_METADATA_RESOLVED, COL_WIDTH, COL_HEIGHT,
                COL_ASPECT_RATIO, COL_DURATION_SECONDS, COL_IS_SHORT, COL_REASON
            ),
            null,
            null,
            null,
            null,
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val itemId = cursor.getString(0)
                result[itemId] = ShortsCachedClassification(
                    itemId = itemId,
                    sourceFingerprint = cursor.getString(1).orEmpty(),
                    metadataResolved = cursor.getInt(2) != 0,
                    width = cursor.nullableInt(3),
                    height = cursor.nullableInt(4),
                    aspectRatio = cursor.nullableDouble(5),
                    durationSeconds = cursor.nullableDouble(6),
                    isShort = cursor.getInt(7) != 0,
                    reason = cursor.getString(8).orEmpty()
                )
            }
        }
        return result
    }

    @Synchronized
    override fun entries(): List<ShortsIndexEntry> {
        val result = mutableListOf<ShortsIndexEntry>()
        val db = helper.readableDatabase
        db.query(TABLE_ITEMS, arrayOf(COL_ITEM_JSON), null, null, null, null, null).use { cursor ->
            while (cursor.moveToNext()) {
                val raw = cursor.getString(0) ?: continue
                try {
                    ShortsIndexEntry.fromStorageJson(org.json.JSONObject(raw))?.let { result.add(it) }
                } catch (_: Exception) {
                    // Skip a corrupted row without discarding the rest of the index.
                }
            }
        }
        return result
    }

    @Synchronized
    override fun readMeta(): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val db = helper.readableDatabase
        db.query(TABLE_META, arrayOf(COL_META_KEY, COL_META_VALUE), null, null, null, null, null)
            .use { cursor ->
                while (cursor.moveToNext()) {
                    val key = cursor.getString(0) ?: continue
                    result[key] = cursor.getString(1).orEmpty()
                }
            }
        return result
    }

    @Synchronized
    override fun putMeta(values: Map<String, String>) {
        if (values.isEmpty()) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for ((key, value) in values) {
                if (key.isBlank()) continue
                val cv = ContentValues().apply {
                    put(COL_META_KEY, key)
                    put(COL_META_VALUE, value)
                }
                db.insertWithOnConflict(TABLE_META, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    override fun upsertPage(entries: List<ShortsIndexEntry>, libraryId: String, libraryName: String) {
        if (entries.isEmpty()) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (entry in entries) {
                val cv = ContentValues().apply {
                    put(COL_ITEM_ID, entry.item.id)
                    put(COL_LIBRARY_ID, entry.libraryId)
                    put(COL_LIBRARY_NAME, entry.libraryName)
                    put(COL_ITEM_JSON, entry.toStorageJson().toString())
                    put(COL_SOURCE_FINGERPRINT, entry.sourceFingerprint)
                    put(COL_METADATA_RESOLVED, if (entry.metadataResolved) 1 else 0)
                    if (entry.width != null) put(COL_WIDTH, entry.width) else putNull(COL_WIDTH)
                    if (entry.height != null) put(COL_HEIGHT, entry.height) else putNull(COL_HEIGHT)
                    if (entry.aspectRatio != null) put(COL_ASPECT_RATIO, entry.aspectRatio) else putNull(COL_ASPECT_RATIO)
                    if (entry.durationSeconds != null) put(COL_DURATION_SECONDS, entry.durationSeconds) else putNull(COL_DURATION_SECONDS)
                    put(COL_IS_SHORT, if (entry.isShort) 1 else 0)
                    put(COL_REASON, entry.reason)
                    put(COL_INDEXED_AT, entry.indexedAt)
                }
                db.insertWithOnConflict(TABLE_ITEMS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                val membership = ContentValues().apply {
                    put(COL_MEMBERSHIP_LIBRARY_ID, libraryId.ifBlank { entry.libraryId })
                    put(COL_MEMBERSHIP_LIBRARY_NAME, libraryName.ifBlank { entry.libraryName })
                    put(COL_MEMBERSHIP_ITEM_ID, entry.item.id)
                }
                db.insertWithOnConflict(
                    TABLE_MEMBERSHIPS,
                    null,
                    membership,
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    override fun completeLibrary(libraryId: String, seenItemIds: Set<String>) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val existing = mutableSetOf<String>()
            db.query(
                TABLE_MEMBERSHIPS,
                arrayOf(COL_MEMBERSHIP_ITEM_ID),
                "$COL_MEMBERSHIP_LIBRARY_ID=?",
                arrayOf(libraryId),
                null,
                null,
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { existing.add(it) }
                }
            }
            for (itemId in existing) {
                if (itemId !in seenItemIds) {
                    db.delete(
                        TABLE_MEMBERSHIPS,
                        "$COL_MEMBERSHIP_LIBRARY_ID=? AND $COL_MEMBERSHIP_ITEM_ID=?",
                        arrayOf(libraryId, itemId)
                    )
                }
            }
            // Re-point items that are still present in another library.
            db.execSQL(
                "UPDATE $TABLE_ITEMS SET " +
                    "$COL_LIBRARY_ID = (SELECT m.$COL_MEMBERSHIP_LIBRARY_ID FROM $TABLE_MEMBERSHIPS m " +
                    "WHERE m.$COL_MEMBERSHIP_ITEM_ID = $TABLE_ITEMS.$COL_ITEM_ID ORDER BY m.$COL_MEMBERSHIP_LIBRARY_ID LIMIT 1), " +
                    "$COL_LIBRARY_NAME = (SELECT m.$COL_MEMBERSHIP_LIBRARY_NAME FROM $TABLE_MEMBERSHIPS m " +
                    "WHERE m.$COL_MEMBERSHIP_ITEM_ID = $TABLE_ITEMS.$COL_ITEM_ID ORDER BY m.$COL_MEMBERSHIP_LIBRARY_ID LIMIT 1) " +
                    "WHERE NOT EXISTS (SELECT 1 FROM $TABLE_MEMBERSHIPS m WHERE m.$COL_MEMBERSHIP_ITEM_ID = $TABLE_ITEMS.$COL_ITEM_ID " +
                    "AND m.$COL_MEMBERSHIP_LIBRARY_ID = $TABLE_ITEMS.$COL_LIBRARY_ID)"
            )
            db.execSQL(
                "DELETE FROM $TABLE_ITEMS WHERE NOT EXISTS (" +
                    "SELECT 1 FROM $TABLE_MEMBERSHIPS m WHERE m.$COL_MEMBERSHIP_ITEM_ID = $TABLE_ITEMS.$COL_ITEM_ID)"
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    override fun deleteAll() {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_ITEMS, null, null)
            db.delete(TABLE_MEMBERSHIPS, null, null)
            db.delete(TABLE_META, null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    override fun close() {
        helper.close()
    }

    private fun Cursor.nullableInt(index: Int): Int? =
        if (isNull(index)) null else getInt(index)

    private fun Cursor.nullableDouble(index: Int): Double? =
        if (isNull(index)) null else getDouble(index)

    private class Helper(context: Context) : SQLiteOpenHelper(
        context,
        DATABASE_NAME,
        null,
        DATABASE_VERSION
    ) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS $TABLE_ITEMS (" +
                    "$COL_ITEM_ID TEXT PRIMARY KEY NOT NULL, " +
                    "$COL_LIBRARY_ID TEXT NOT NULL, " +
                    "$COL_LIBRARY_NAME TEXT NOT NULL DEFAULT '', " +
                    "$COL_ITEM_JSON TEXT NOT NULL, " +
                    "$COL_SOURCE_FINGERPRINT TEXT NOT NULL, " +
                    "$COL_METADATA_RESOLVED INTEGER NOT NULL DEFAULT 0, " +
                    "$COL_WIDTH INTEGER, " +
                    "$COL_HEIGHT INTEGER, " +
                    "$COL_ASPECT_RATIO REAL, " +
                    "$COL_DURATION_SECONDS REAL, " +
                    "$COL_IS_SHORT INTEGER NOT NULL DEFAULT 0, " +
                    "$COL_REASON TEXT NOT NULL DEFAULT '', " +
                    "$COL_INDEXED_AT INTEGER NOT NULL DEFAULT 0" +
                    ")"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS $TABLE_MEMBERSHIPS (" +
                    "$COL_MEMBERSHIP_LIBRARY_ID TEXT NOT NULL, " +
                    "$COL_MEMBERSHIP_LIBRARY_NAME TEXT NOT NULL DEFAULT '', " +
                    "$COL_MEMBERSHIP_ITEM_ID TEXT NOT NULL, " +
                    "PRIMARY KEY ($COL_MEMBERSHIP_LIBRARY_ID, $COL_MEMBERSHIP_ITEM_ID)" +
                    ")"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS $TABLE_META (" +
                    "$COL_META_KEY TEXT PRIMARY KEY NOT NULL, " +
                    "$COL_META_VALUE TEXT NOT NULL" +
                    ")"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_shorts_items_is_short ON $TABLE_ITEMS ($COL_IS_SHORT)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_shorts_memberships_item ON $TABLE_MEMBERSHIPS ($COL_MEMBERSHIP_ITEM_ID)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // v1 is the first schema; rebuild if a future version changes it.
            db.execSQL("DROP TABLE IF EXISTS $TABLE_ITEMS")
            db.execSQL("DROP TABLE IF EXISTS $TABLE_MEMBERSHIPS")
            db.execSQL("DROP TABLE IF EXISTS $TABLE_META")
            onCreate(db)
        }
    }

    companion object {
        const val DATABASE_NAME = "shorts_index.db"
        private const val DATABASE_VERSION = 1
        const val TABLE_ITEMS = "shorts_items"
        const val TABLE_MEMBERSHIPS = "shorts_memberships"
        const val TABLE_META = "shorts_meta"
        const val COL_ITEM_ID = "item_id"
        const val COL_LIBRARY_ID = "library_id"
        const val COL_LIBRARY_NAME = "library_name"
        const val COL_ITEM_JSON = "item_json"
        const val COL_SOURCE_FINGERPRINT = "source_fingerprint"
        const val COL_METADATA_RESOLVED = "metadata_resolved"
        const val COL_WIDTH = "width"
        const val COL_HEIGHT = "height"
        const val COL_ASPECT_RATIO = "aspect_ratio"
        const val COL_DURATION_SECONDS = "duration_seconds"
        const val COL_IS_SHORT = "is_short"
        const val COL_REASON = "reason"
        const val COL_INDEXED_AT = "indexed_at"
        const val COL_MEMBERSHIP_LIBRARY_ID = "library_id"
        const val COL_MEMBERSHIP_LIBRARY_NAME = "library_name"
        const val COL_MEMBERSHIP_ITEM_ID = "item_id"
        const val COL_META_KEY = "meta_key"
        const val COL_META_VALUE = "meta_value"
    }
}
