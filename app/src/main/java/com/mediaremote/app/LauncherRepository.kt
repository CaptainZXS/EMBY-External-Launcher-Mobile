package com.mediaremote.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Central persistent repository backed by [LauncherDatabase]. All media,
 * Continue Watching, playback and local-media queries are account-scoped by
 * `account_key = serverId|userId` so cached data never leaks across accounts.
 */
class LauncherRepository(context: Context, private val artworkStore: ArtworkStore? = null) {
    private val appContext = context.applicationContext
    private val helper = LauncherDatabase(appContext)

    fun accountKey(serverId: String, userId: String): String {
        val s = serverId.trim().ifBlank { "unknown-server" }
        val u = userId.trim().ifBlank { "unknown-user" }
        return "$s|$u"
    }

    fun lastDatabaseError(): String = helper.lastError

    // ------------------------------------------------------------------ meta

    fun setMeta(key: String, value: String) {
        val db = helper.openWritableSafe() ?: return
        try {
            val values = ContentValues().apply {
                put("key", key)
                put("value", value)
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("sync_meta", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (e: Exception) {
            Log.w(TAG, "setMeta failed: ${e.message.orEmpty()}")
        }
    }

    fun getMeta(key: String): String {
        val db = helper.openWritableSafe() ?: return ""
        return try {
            db.rawQuery("SELECT value FROM sync_meta WHERE key=?", arrayOf(key)).use { c ->
                if (c.moveToFirst()) c.getString(0) ?: "" else ""
            }
        } catch (_: Exception) { "" }
    }

    // ---------------------------------------------------------------- libraries

    fun saveLibraries(accountKey: String, serverId: String, userId: String, libraries: JSONArray) {
        val db = helper.openWritableSafe() ?: return
        val now = System.currentTimeMillis()
        try {
            db.beginTransaction()
            try {
                val keep = mutableSetOf<String>()
                for (i in 0 until libraries.length()) {
                    val lib = libraries.optJSONObject(i) ?: continue
                    val id = lib.optString("Id").ifBlank { lib.optString("id") }.trim()
                    if (id.isEmpty()) continue
                    keep.add(id)
                    val imageTags = lib.optJSONObject("ImageTags")?.toString()?.ifBlank { null }
                    val values = ContentValues().apply {
                        put("account_key", accountKey)
                        put("server_id", serverId)
                        put("user_id", userId)
                        put("library_id", id)
                        put("name", lib.optString("Name").ifBlank { lib.optString("name") })
                        put("collection_type", lib.optString("CollectionType"))
                        put("type", lib.optString("Type"))
                        put("child_count", lib.optInt("ChildCount", 0))
                        put("artwork_tag", imageTags)
                        put("raw_json", lib.toString())
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("libraries", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                // Remove libraries that truly no longer exist on the server.
                val existing = mutableListOf<String>()
                db.rawQuery("SELECT library_id FROM libraries WHERE account_key=?", arrayOf(accountKey)).use { c ->
                    while (c.moveToNext()) existing.add(c.getString(0))
                }
                for (id in existing) {
                    if (!keep.contains(id)) db.delete("libraries", "account_key=? AND library_id=?", arrayOf(accountKey, id))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            setMeta("last_library_sync:$accountKey", now.toString())
        } catch (e: Exception) {
            Log.w(TAG, "saveLibraries failed: ${e.message.orEmpty()}")
        }
    }

    fun getLibraries(accountKey: String): JSONArray {
        val out = JSONArray()
        val db = helper.openWritableSafe() ?: return out
        try {
            db.rawQuery("SELECT raw_json, library_id, name, collection_type, type, child_count FROM libraries WHERE account_key=? ORDER BY name COLLATE NOCASE", arrayOf(accountKey)).use { c ->
                while (c.moveToNext()) {
                    val raw = c.getString(0)
                    val parsed = try { if (raw.isNullOrBlank()) null else JSONObject(raw) } catch (_: Exception) { null }
                    val obj = parsed ?: JSONObject().apply {
                        put("Id", c.getString(1))
                        put("Name", c.getString(2) ?: "Library")
                        put("CollectionType", c.getString(3) ?: "")
                        put("Type", c.getString(4) ?: "CollectionFolder")
                        put("ChildCount", c.getInt(5))
                    }
                    out.put(obj)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "getLibraries failed: ${e.message.orEmpty()}")
        }
        return out
    }

    // -------------------------------------------------------------------- items

    fun saveItems(
        accountKey: String,
        serverId: String,
        userId: String,
        items: JSONArray,
        parentId: String? = null,
        libraryId: String? = null
    ) {
        if (items.length() == 0) return
        val db = helper.openWritableSafe() ?: return
        val now = System.currentTimeMillis()
        try {
            db.beginTransaction()
            try {
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val id = item.optString("Id").ifBlank { item.optString("id") }.trim()
                    if (id.isEmpty()) continue
                    val existingParent: String? = null
                    val values = ContentValues()
                    val rawPath = item.optString("Path")
                    val originalFilename = item.optString("OriginalFilename").ifBlank {
                        rawPath.substringAfterLast('/').substringAfterLast('\\')
                    }
                    val userData = item.optJSONObject("UserData")
                    val watched = if (userData?.optBoolean("Played", false) == true) 1 else 0
                    val position = userData?.optLong("PlaybackPositionTicks", 0L) ?: 0L
                    val lastPlayed = parseEmbyDate(userData?.optString("LastPlayedDate").orEmpty())
                    val type = item.optString("Type")
                    val isFolder = if (item.has("IsFolder")) item.optBoolean("IsFolder", false) else isFolderType(type)
                    val mediaType = item.optString("MediaType")
                    val playable = if (isFolder) 0 else if (mediaType.equals("Video", true) || mediaType.equals("Audio", true) ||
                        type in setOf("Movie", "Episode", "Audio", "MusicVideo", "Video", "Trailer", "Recording")) 1 else 0
                    val imageTags = item.optJSONObject("ImageTags")?.toString()
                    val genres = item.optJSONArray("Genres")?.let { arr ->
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }.joinToString(", ")
                    } ?: item.optString("Genres")
                    values.put("account_key", accountKey)
                    values.put("server_id", serverId)
                    values.put("user_id", userId)
                    values.put("item_id", id)
                    val parent = parentId ?: item.optString("ParentId").ifBlank { null }
                    if (parent != null) values.put("parent_id", parent) else values.putNull("parent_id")
                    val lib = libraryId ?: item.optString("LibraryId").ifBlank { null }
                    if (lib != null) values.put("library_id", lib) else values.putNull("library_id")
                    values.put("name", item.optString("Name").ifBlank { item.optString("title").ifBlank { originalFilename } })
                    values.put("original_title", item.optString("OriginalTitle"))
                    values.put("original_filename", LocalCipher.encrypt(originalFilename))
                    values.put("overview_cipher", LocalCipher.encrypt(item.optString("Overview")))
                    values.put("release_date", item.optString("PremiereDate").ifBlank { item.optString("ProductionYear").toString() })
                    values.put("year", item.optInt("ProductionYear", 0))
                    values.put("runtime_ticks", item.optLong("RunTimeTicks", 0L))
                    values.put("genres", genres)
                    values.put("rating", item.optDouble("CommunityRating", 0.0).takeIf { !it.isNaN() } ?: 0.0)
                    values.put("media_type", mediaType)
                    values.put("item_type", type)
                    values.put("collection_type", item.optString("CollectionType"))
                    values.put("series_id", item.optString("SeriesId"))
                    values.put("series_name", item.optString("SeriesName"))
                    values.put("season_id", item.optString("SeasonId"))
                    values.put("season_number", item.optInt("ParentIndexNumber", 0))
                    values.put("episode_number", item.optInt("IndexNumber", 0))
                    values.put("child_count", item.optInt("ChildCount", 0))
                    values.put("is_folder", if (isFolder) 1 else 0)
                    values.put("playable", playable)
                    values.put("image_tags", imageTags)
                    values.put("raw_cipher", LocalCipher.encrypt(item.toString()))
                    values.put("watched", watched)
                    values.put("playback_position_ticks", position)
                    values.put("last_played_at", lastPlayed)
                    values.put("resume_ticks", position)
                    values.put("updated_at", now)
                    // Preserve library_id/parent_id across upserts when this call did not provide one.
                    if (parent == null || lib == null) {
                        db.rawQuery("SELECT parent_id, library_id FROM items WHERE account_key=? AND item_id=?", arrayOf(accountKey, id)).use { c ->
                            if (c.moveToFirst()) {
                                if (parent == null && !c.isNull(0)) values.put("parent_id", c.getString(0))
                                if (lib == null && !c.isNull(1)) values.put("library_id", c.getString(1))
                            }
                        }
                    }
                    db.insertWithOnConflict("items", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            Log.w(TAG, "saveItems failed: ${e.message.orEmpty()}")
        }
    }

    /**
     * Removes cached items for a library that no longer exist on the server.
     * Called only after a complete paginated sync of that library.
     */
    fun pruneStaleLibraryItems(accountKey: String, libraryId: String, seenIds: Set<String>): Int {
        if (libraryId.isBlank()) return 0
        val db = helper.openWritableSafe() ?: return 0
        var deleted = 0
        try {
            db.beginTransaction()
            try {
                if (seenIds.isEmpty()) {
                    deleted = db.delete("items", "account_key=? AND library_id=?", arrayOf(accountKey, libraryId))
                } else {
                    val chunks = seenIds.chunked(500)
                    val clauses = StringBuilder()
                    val args = mutableListOf<String>()
                    for (chunk in chunks) {
                        if (clauses.isNotEmpty()) clauses.append(',')
                        clauses.append(chunk.joinToString(",") { "?" })
                        args.addAll(chunk)
                    }
                    args.add(0, accountKey)
                    args.add(1, libraryId)
                    deleted = db.delete(
                        "items",
                        "account_key=? AND library_id=? AND item_id NOT IN (${clauses})",
                        args.toTypedArray()
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            Log.w(TAG, "pruneStaleLibraryItems failed: ${e.message.orEmpty()}")
        }
        return deleted
    }

    fun getItems(
        accountKey: String,
        parentId: String?,
        limit: Int = 200,
        offset: Int = 0
    ): JSONArray {
        val out = JSONArray()
        val db = helper.openWritableSafe() ?: return out
        try {
            val selection: String
            val args: Array<String>
            if (parentId != null) {
                selection = "i.account_key=? AND i.parent_id=?"
                args = arrayOf(accountKey, parentId)
            } else {
                selection = "i.account_key=?"
                args = arrayOf(accountKey)
            }
            val sql = "SELECT i.raw_cipher, i.item_id, i.name, i.item_type, i.is_folder, i.child_count, " +
                "i.original_filename, i.overview_cipher, i.series_id, i.series_name, i.season_number, i.episode_number, " +
                "i.runtime_ticks, i.image_tags, i.watched, i.playback_position_ticks, i.last_played_at, " +
                "p.position_ticks, p.pending, p.completed " +
                "FROM items i LEFT JOIN playback_state p ON p.account_key=i.account_key AND p.item_id=i.item_id " +
                "WHERE $selection ORDER BY i.name COLLATE NOCASE LIMIT ? OFFSET ?"
            val fullArgs = args + arrayOf(limit.toString(), offset.toString())
            db.rawQuery(sql, fullArgs).use { c ->
                while (c.moveToNext()) {
                    val item = itemFromCursor(c) ?: continue
                    out.put(item)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "getItems failed: ${e.message.orEmpty()}")
        }
        return out
    }

    fun countItems(accountKey: String): Int {
        val db = helper.openWritableSafe() ?: return 0
        return try {
            db.rawQuery("SELECT COUNT(*) FROM items WHERE account_key=?", arrayOf(accountKey)).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        } catch (_: Exception) { 0 }
    }

    private fun itemFromCursor(c: Cursor): JSONObject? {
        return try {
            val itemId = c.getString(1)
            val rawCipher = c.getString(0)
            val decryptedRaw = LocalCipher.decrypt(rawCipher)
            val obj = if (!decryptedRaw.isNullOrBlank()) {
                try { JSONObject(decryptedRaw) } catch (_: Exception) { null }
            } else null
            val item = obj ?: JSONObject().apply {
                put("Id", itemId)
                put("Name", c.getString(2) ?: "Item")
                put("Type", c.getString(3) ?: "Video")
                put("IsFolder", c.getInt(4) != 0)
                put("ChildCount", c.getInt(5))
                put("Overview", LocalCipher.decrypt(c.getString(7)) ?: "")
                put("SeriesId", c.getString(8) ?: "")
                put("SeriesName", c.getString(9) ?: "")
                put("ParentIndexNumber", c.getInt(10))
                put("IndexNumber", c.getInt(11))
                put("RunTimeTicks", c.getLong(12))
                val tags = c.getString(13)
                if (!tags.isNullOrBlank()) {
                    try { put("ImageTags", JSONObject(tags)) } catch (_: Exception) { }
                }
                put("_cachedFallback", true)
            }
            val userData = item.optJSONObject("UserData") ?: JSONObject()
            val serverPosition = c.getLong(15)
            val localPos = if (c.isNull(17)) -1L else c.getLong(17)
            val pending = !c.isNull(18) && c.getInt(18) != 0
            val completed = !c.isNull(19) && c.getInt(19) != 0
            val position = if (pending && localPos >= 0) localPos else serverPosition
            userData.put("PlaybackPositionTicks", position)
            if (!c.isNull(14)) {
                val watched = c.getInt(14) != 0 || completed
                userData.put("Played", watched)
            }
            if (c.getLong(16) > 0) userData.put("_lastPlayedAt", c.getLong(16))
            item.put("UserData", userData)
            item.put("_offlineCached", true)
            item.put("_pendingSync", pending)
            item
        } catch (_: Exception) {
            null
        }
    }

    // --------------------------------------------------------- continue watching

    fun saveContinueWatching(accountKey: String, serverId: String, userId: String, resumeItems: JSONArray) {
        // Persist the item metadata first so cached Continue Watching has full artwork fields.
        saveItems(accountKey, serverId, userId, resumeItems)
        val db = helper.openWritableSafe() ?: return
        val now = System.currentTimeMillis()
        try {
            db.beginTransaction()
            try {
                val pendingIds = mutableSetOf<String>()
                db.rawQuery("SELECT DISTINCT item_id FROM pending_playback WHERE account_key=?", arrayOf(accountKey)).use { c ->
                    while (c.moveToNext()) pendingIds.add(c.getString(0))
                }
                val serverKeep = mutableSetOf<String>()
                for (i in 0 until resumeItems.length()) {
                    val item = resumeItems.optJSONObject(i) ?: continue
                    val itemId = item.optString("Id").ifBlank { item.optString("id") }
                    if (itemId.isEmpty()) continue
                    val userData = item.optJSONObject("UserData")
                    val serverPosition = userData?.optLong("PlaybackPositionTicks", 0L) ?: 0L
                    val watched = userData?.optBoolean("Played", false) == true
                    if (serverPosition <= 0L || watched) continue
                    serverKeep.add(itemId)
                    val localPosition = pendingIds.contains(itemId)
                    val position = if (localPosition) localPlaybackPosition(db, accountKey, itemId).takeIf { it > 0 } ?: serverPosition else serverPosition
                    val lastPlayed = if (localPosition) localLastPlayed(db, accountKey, itemId) else parseEmbyDate(userData?.optString("LastPlayedDate").orEmpty()).let {
                        if (it > 0) it else now
                    }
                    upsertContinueWatching(
                        db, accountKey, item, position,
                        item.optLong("RunTimeTicks", 0L),
                        lastPlayed, false, if (localPosition) "local" else "emby", now
                    )
                    if (!localPosition) {
                        val pv = ContentValues().apply {
                            put("account_key", accountKey)
                            put("item_id", itemId)
                            put("position_ticks", serverPosition)
                            put("runtime_ticks", item.optLong("RunTimeTicks", 0L))
                            put("last_played_at", lastPlayed)
                            put("completed", 0)
                            put("local_position_ticks", serverPosition)
                            put("pending", 0)
                            put("updated_at", now)
                        }
                        db.insertWithOnConflict("playback_state", null, pv, SQLiteDatabase.CONFLICT_REPLACE)
                    }
                }
                // Keep locally pending entries and remove stale non-pending server entries.
                val remove = mutableListOf<String>()
                db.rawQuery("SELECT item_id FROM continue_watching WHERE account_key=?", arrayOf(accountKey)).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        if (!serverKeep.contains(id) && !pendingIds.contains(id)) remove.add(id)
                    }
                }
                for (id in remove) {
                    db.delete("continue_watching", "account_key=? AND item_id=?", arrayOf(accountKey, id))
                }
                // Re-add locally pending items that were not in the server resume list.
                for (id in pendingIds) {
                    if (serverKeep.contains(id)) continue
                    val p = localPlayback(db, accountKey, id) ?: continue
                    if (p.first <= 0 || p.third) continue
                    val itemRaw = loadItemRaw(db, accountKey, id) ?: continue
                    upsertContinueWatching(db, accountKey, itemRaw, p.first, p.second, p.fourth, false, "local", now)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            setMeta("last_resume_sync:$accountKey", now.toString())
        } catch (e: Exception) {
            Log.w(TAG, "saveContinueWatching failed: ${e.message.orEmpty()}")
        }
    }

    private fun localPlaybackPosition(db: SQLiteDatabase, accountKey: String, itemId: String): Long =
        localPlayback(db, accountKey, itemId)?.first ?: 0L

    private fun localLastPlayed(db: SQLiteDatabase, accountKey: String, itemId: String): Long =
        localPlayback(db, accountKey, itemId)?.fourth ?: 0L

    /** returns position, runtime, completed, lastPlayed */
    private fun localPlayback(db: SQLiteDatabase, accountKey: String, itemId: String): Quad? {
        try {
            db.rawQuery("SELECT position_ticks, runtime_ticks, completed, last_played_at FROM playback_state WHERE account_key=? AND item_id=?",
                arrayOf(accountKey, itemId)).use { c ->
                if (c.moveToFirst()) return Quad(c.getLong(0), c.getLong(1), c.getInt(2) != 0, c.getLong(3))
            }
        } catch (_: Exception) { }
        return null
    }

    private data class Quad(val first: Long, val second: Long, val third: Boolean, val fourth: Long)

    private fun loadItemRaw(db: SQLiteDatabase, accountKey: String, itemId: String): JSONObject? {
        try {
            db.rawQuery("SELECT raw_cipher, item_id, name, item_type, series_id, series_name, season_number, episode_number, runtime_ticks, image_tags FROM items WHERE account_key=? AND item_id=?",
                arrayOf(accountKey, itemId)).use { c ->
                if (!c.moveToFirst()) return null
                val decrypted = LocalCipher.decrypt(c.getString(0))
                val obj = if (!decrypted.isNullOrBlank()) try { JSONObject(decrypted) } catch (_: Exception) { null } else null
                return obj ?: JSONObject().apply {
                    put("Id", itemId)
                    put("Name", c.getString(2) ?: "Item")
                    put("Type", c.getString(3) ?: "Video")
                    put("SeriesId", c.getString(4) ?: "")
                    put("SeriesName", c.getString(5) ?: "")
                    put("ParentIndexNumber", c.getInt(6))
                    put("IndexNumber", c.getInt(7))
                    put("RunTimeTicks", c.getLong(8))
                    val tags = c.getString(9)
                    if (!tags.isNullOrBlank()) try { put("ImageTags", JSONObject(tags)) } catch (_: Exception) { }
                }
            }
        } catch (_: Exception) { return null }
    }

    private fun upsertContinueWatching(
        db: SQLiteDatabase,
        accountKey: String,
        item: JSONObject,
        positionTicks: Long,
        runtimeTicks: Long,
        lastPlayedAt: Long,
        watched: Boolean,
        source: String,
        now: Long
    ) {
        val itemId = item.optString("Id").ifBlank { item.optString("id") }
        if (itemId.isEmpty()) return
        val runtime = if (runtimeTicks > 0) runtimeTicks else item.optLong("RunTimeTicks", 0L)
        val percent = if (runtime > 0) (positionTicks.toDouble() / runtime.toDouble()).coerceIn(0.0, 1.0) else 0.0
        val values = ContentValues().apply {
            put("account_key", accountKey)
            put("item_id", itemId)
            put("position_ticks", positionTicks)
            put("runtime_ticks", runtime)
            put("percent", percent)
            put("last_played_at", lastPlayedAt)
            put("watched", if (watched) 1 else 0)
            put("series_id", item.optString("SeriesId"))
            put("series_name", item.optString("SeriesName"))
            put("season_number", item.optInt("ParentIndexNumber", 0))
            put("episode_number", item.optInt("IndexNumber", 0))
            put("source", source)
            put("updated_at", now)
        }
        db.insertWithOnConflict("continue_watching", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun loadContinueWatching(accountKey: String, limit: Int = 20): JSONArray {
        val out = JSONArray()
        val db = helper.openWritableSafe() ?: return out
        try {
            val sql = "SELECT c.item_id, c.position_ticks, c.runtime_ticks, c.last_played_at, c.watched, c.source, " +
                "i.raw_cipher, i.name, i.item_type, i.series_name, i.season_number, i.episode_number, i.runtime_ticks, i.image_tags, " +
                "p.pending " +
                "FROM continue_watching c " +
                "LEFT JOIN items i ON i.account_key=c.account_key AND i.item_id=c.item_id " +
                "LEFT JOIN playback_state p ON p.account_key=c.account_key AND p.item_id=c.item_id " +
                "WHERE c.account_key=? ORDER BY c.last_played_at DESC LIMIT ?"
            db.rawQuery(sql, arrayOf(accountKey, limit.toString())).use { c ->
                while (c.moveToNext()) {
                    val itemId = c.getString(0)
                    val decrypted = LocalCipher.decrypt(c.getString(6))
                    val raw = if (!decrypted.isNullOrBlank()) try { JSONObject(decrypted) } catch (_: Exception) { null } else null
                    val item = raw ?: JSONObject().apply {
                        put("Id", itemId)
                        put("Name", c.getString(7) ?: "Continue Watching")
                        put("Type", c.getString(8) ?: "Video")
                        put("SeriesName", c.getString(9) ?: "")
                        put("ParentIndexNumber", c.getInt(10))
                        put("IndexNumber", c.getInt(11))
                        put("RunTimeTicks", c.getLong(12))
                        val tags = c.getString(13)
                        if (!tags.isNullOrBlank()) try { put("ImageTags", JSONObject(tags)) } catch (_: Exception) { }
                        put("_cachedFallback", true)
                    }
                    val userData = item.optJSONObject("UserData") ?: JSONObject()
                    userData.put("PlaybackPositionTicks", c.getLong(1))
                    userData.put("Played", c.getInt(4) != 0)
                    item.put("UserData", userData)
                    item.put("RunTimeTicks", if (c.getLong(2) > 0) c.getLong(2) else item.optLong("RunTimeTicks", 0L))
                    item.put("_offlineResumeTicks", c.getLong(1))
                    item.put("_lastPlayedAt", c.getLong(3))
                    item.put("_offlineSource", c.getString(5) ?: "emby")
                    item.put("_offlineCached", true)
                    item.put("_pendingSync", !c.isNull(14) && c.getInt(14) != 0)
                    out.put(item)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "loadContinueWatching failed: ${e.message.orEmpty()}")
        }
        return out
    }

    // ----------------------------------------------------------- playback state

    fun recordPlaybackEvent(
        accountKey: String,
        serverId: String,
        userId: String,
        itemId: String,
        action: String,
        positionTicks: Long,
        runtimeTicks: Long,
        endpoint: String,
        payloadJson: String
    ): Long {
        val db = helper.openWritableSafe() ?: return -1L
        val now = System.currentTimeMillis()
        val norm = action.lowercase(Locale.US)
        val completed = norm == "completed" ||
            (norm == "stopped" && runtimeTicks > 0 && positionTicks >= (runtimeTicks * 9 / 10))
        try {
            var pendingId = -1L
            db.beginTransaction()
            try {
                // Local authoritative recovery state (used until Emby acknowledges).
                val psv = ContentValues().apply {
                    put("account_key", accountKey)
                    put("item_id", itemId)
                    put("position_ticks", positionTicks)
                    put("runtime_ticks", runtimeTicks)
                    put("last_played_at", now)
                    put("completed", if (completed) 1 else 0)
                    put("local_position_ticks", positionTicks)
                    put("pending", 1)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("playback_state", null, psv, SQLiteDatabase.CONFLICT_REPLACE)

                val itemValues = ContentValues().apply {
                    put("playback_position_ticks", positionTicks)
                    put("resume_ticks", if (completed) 0L else positionTicks)
                    put("last_played_at", now)
                    put("updated_at", now)
                    if (completed) put("watched", 1)
                }
                try {
                    db.update("items", itemValues, "account_key=? AND item_id=?", arrayOf(accountKey, itemId))
                } catch (_: Exception) { }

                if (completed || positionTicks <= 0L) {
                    db.delete("continue_watching", "account_key=? AND item_id=?", arrayOf(accountKey, itemId))
                } else {
                    val itemRaw = loadItemRaw(db, accountKey, itemId) ?: JSONObject().apply {
                        put("Id", itemId)
                        put("Name", itemId)
                    }
                    upsertContinueWatching(db, accountKey, itemRaw, positionTicks, runtimeTicks, now, false, "local", now)
                }

                val actionKey = when (norm) {
                    "started" -> "started"
                    "stopped", "completed" -> "stopped"
                    else -> "progress"
                }
                pendingId = when (actionKey) {
                    "progress" -> {
                        var existingId = -1L
                        db.rawQuery("SELECT id FROM pending_playback WHERE account_key=? AND item_id=? AND action='progress' ORDER BY id DESC LIMIT 1",
                            arrayOf(accountKey, itemId)).use { c -> if (c.moveToFirst()) existingId = c.getLong(0) }
                        if (existingId > 0) {
                            val v = ContentValues().apply {
                                put("endpoint", endpoint)
                                put("payload", payloadJson)
                                put("position_ticks", positionTicks)
                                put("runtime_ticks", runtimeTicks)
                                put("last_attempt_at", 0L)
                                put("last_error", "")
                            }
                            db.update("pending_playback", v, "id=?", arrayOf(existingId.toString()))
                            existingId
                        } else {
                            val v = ContentValues().apply {
                                put("account_key", accountKey); put("server_id", serverId); put("user_id", userId)
                                put("item_id", itemId); put("action", "progress"); put("endpoint", endpoint)
                                put("payload", payloadJson); put("position_ticks", positionTicks)
                                put("runtime_ticks", runtimeTicks); put("created_at", now)
                            }
                            db.insert("pending_playback", null, v)
                        }
                    }
                    "stopped" -> {
                        // Coalesce obsolete progress reports; keep pending start so Emby sees a start before stop.
                        db.delete("pending_playback", "account_key=? AND item_id=? AND action IN ('progress','stopped')", arrayOf(accountKey, itemId))
                        val v = ContentValues().apply {
                            put("account_key", accountKey); put("server_id", serverId); put("user_id", userId)
                            put("item_id", itemId); put("action", "stopped"); put("endpoint", endpoint)
                            put("payload", payloadJson); put("position_ticks", positionTicks)
                            put("runtime_ticks", runtimeTicks); put("created_at", now)
                        }
                        db.insert("pending_playback", null, v)
                    }
                    else -> {
                        // started: avoid duplicate pending started rows for the same item.
                        var existingId = -1L
                        db.rawQuery("SELECT id FROM pending_playback WHERE account_key=? AND item_id=? AND action='started' ORDER BY id DESC LIMIT 1",
                            arrayOf(accountKey, itemId)).use { c -> if (c.moveToFirst()) existingId = c.getLong(0) }
                        if (existingId > 0) {
                            val v = ContentValues().apply {
                                put("payload", payloadJson); put("position_ticks", positionTicks)
                                put("endpoint", endpoint); put("last_error", "")
                            }
                            db.update("pending_playback", v, "id=?", arrayOf(existingId.toString()))
                            existingId
                        } else {
                            val v = ContentValues().apply {
                                put("account_key", accountKey); put("server_id", serverId); put("user_id", userId)
                                put("item_id", itemId); put("action", "started"); put("endpoint", endpoint)
                                put("payload", payloadJson); put("position_ticks", positionTicks)
                                put("runtime_ticks", runtimeTicks); put("created_at", now)
                            }
                            db.insert("pending_playback", null, v)
                        }
                    }
                }
                // If action stopped/completed, clear pending progress rows already handled above.
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            return pendingId
        } catch (e: Exception) {
            Log.w(TAG, "recordPlaybackEvent failed: ${e.message.orEmpty()}")
            return -1L
        }
    }

    fun pendingPlayback(accountKey: String, limit: Int = 100): JSONArray {
        val out = JSONArray()
        val db = helper.openWritableSafe() ?: return out
        try {
            db.rawQuery("SELECT id, account_key, server_id, user_id, item_id, action, endpoint, payload, position_ticks, runtime_ticks, attempts, last_error FROM pending_playback WHERE account_key=? AND attempts < 10 AND item_id NOT LIKE 'local:%' ORDER BY id ASC LIMIT ?",
                arrayOf(accountKey, limit.toString())).use { c ->
                while (c.moveToNext()) {
                    out.put(JSONObject()
                        .put("id", c.getLong(0))
                        .put("accountKey", c.getString(1))
                        .put("serverId", c.getString(2) ?: "")
                        .put("userId", c.getString(3) ?: "")
                        .put("itemId", c.getString(4))
                        .put("action", c.getString(5))
                        .put("endpoint", c.getString(6))
                        .put("payload", c.getString(7))
                        .put("positionTicks", c.getLong(8))
                        .put("runtimeTicks", c.getLong(9))
                        .put("attempts", c.getInt(10))
                        .put("lastError", c.getString(11) ?: ""))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "pendingPlayback failed: ${e.message.orEmpty()}")
        }
        return out
    }

    fun pendingPlaybackCount(accountKey: String): Int {
        val db = helper.openWritableSafe() ?: return 0
        return try {
            db.rawQuery("SELECT COUNT(*) FROM pending_playback WHERE account_key=?", arrayOf(accountKey)).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        } catch (_: Exception) { 0 }
    }

    fun acknowledgePending(id: Long, accountKey: String): Boolean {
        val db = helper.openWritableSafe() ?: return false
        return try {
            var itemId: String? = null
            db.beginTransaction()
            try {
                db.rawQuery("SELECT item_id FROM pending_playback WHERE id=? AND account_key=?", arrayOf(id.toString(), accountKey)).use { c ->
                    if (c.moveToFirst()) itemId = c.getString(0)
                }
                val deleted = db.delete("pending_playback", "id=? AND account_key=?", arrayOf(id.toString(), accountKey))
                if (itemId != null) {
                    val remaining = db.rawQuery("SELECT COUNT(*) FROM pending_playback WHERE account_key=? AND item_id=?", arrayOf(accountKey, itemId)).use { c ->
                        if (c.moveToFirst()) c.getInt(0) else 0
                    }
                    if (remaining == 0) {
                        val v = ContentValues().apply {
                            put("pending", 0)
                            put("updated_at", System.currentTimeMillis())
                        }
                        db.update("playback_state", v, "account_key=? AND item_id=?", arrayOf(accountKey, itemId))
                    }
                }
                db.setTransactionSuccessful()
                deleted > 0
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            Log.w(TAG, "acknowledgePending failed: ${e.message.orEmpty()}")
            false
        }
    }

    fun markPendingFailed(id: Long, error: String) {
        val db = helper.openWritableSafe() ?: return
        try {
            db.execSQL("UPDATE pending_playback SET attempts=attempts+1, last_attempt_at=?, last_error=? WHERE id=?",
                arrayOf(System.currentTimeMillis().toString(), error.take(300), id.toString()))
        } catch (_: Exception) { }
    }

    /** Purges legacy local-file rows that can never be acknowledged by Emby. */
    fun discardLocalPendingPlayback(): Int {
        val db = helper.openWritableSafe() ?: return 0
        return try {
            db.delete("pending_playback", "item_id LIKE 'local:%'", null)
        } catch (_: Exception) { 0 }
    }

    // ------------------------------------------------------- local directories

    fun addLocalDirectory(treeUri: String, displayName: String) {
        val db = helper.openWritableSafe() ?: return
        val now = System.currentTimeMillis()
        try {
            val values = ContentValues().apply {
                put("tree_uri", treeUri)
                put("display_name", displayName.ifBlank { "Selected folder" })
                put("added_at", now)
                put("last_scan_at", 0L)
                put("accessible", 1)
                put("last_error", "")
                put("indexed_count", 0)
            }
            db.insertWithOnConflict("local_directories", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (e: Exception) {
            Log.w(TAG, "addLocalDirectory failed: ${e.message.orEmpty()}")
        }
    }

    fun touchLocalDirectory(treeUri: String, accessible: Boolean, error: String, indexedCount: Int) {
        val db = helper.openWritableSafe() ?: return
        try {
            val values = ContentValues().apply {
                put("accessible", if (accessible) 1 else 0)
                put("last_error", error.take(300))
                put("last_scan_at", System.currentTimeMillis())
                put("indexed_count", indexedCount)
            }
            db.update("local_directories", values, "tree_uri=?", arrayOf(treeUri))
        } catch (_: Exception) { }
    }

    fun removeLocalDirectory(treeUri: String): Boolean {
        val db = helper.openWritableSafe() ?: return false
        return try {
            db.beginTransaction()
            try {
                db.execSQL("DELETE FROM local_mappings WHERE local_file_uri IN (SELECT file_uri FROM local_files WHERE tree_uri=?)", arrayOf(treeUri))
                db.delete("local_files", "tree_uri=?", arrayOf(treeUri))
                db.delete("local_directories", "tree_uri=?", arrayOf(treeUri))
                db.setTransactionSuccessful()
                true
            } finally {
                db.endTransaction()
            }
        } catch (_: Exception) { false }
    }

    fun getLocalDirectories(): JSONArray {
        val out = JSONArray()
        val db = helper.openWritableSafe() ?: return out
        try {
            db.rawQuery("SELECT d.tree_uri, d.display_name, d.added_at, d.last_scan_at, d.accessible, d.last_error, d.indexed_count, " +
                "(SELECT COUNT(*) FROM local_files f WHERE f.tree_uri=d.tree_uri) " +
                "FROM local_directories d ORDER BY d.added_at ASC", null).use { c ->
                while (c.moveToNext()) {
                    out.put(JSONObject()
                        .put("treeUri", c.getString(0))
                        .put("displayName", c.getString(1) ?: "Selected folder")
                        .put("addedAt", c.getLong(2))
                        .put("lastScanAt", c.getLong(3))
                        .put("accessible", c.getInt(4) != 0)
                        .put("lastError", c.getString(5) ?: "")
                        .put("indexedCount", c.getInt(6))
                        .put("fileCount", c.getInt(7)))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "getLocalDirectories failed: ${e.message.orEmpty()}")
        }
        return out
    }

    fun replaceLocalFiles(treeUri: String, files: JSONArray) {
        val db = helper.openWritableSafe() ?: return
        val now = System.currentTimeMillis()
        try {
            db.beginTransaction()
            try {
                db.delete("local_files", "tree_uri=?", arrayOf(treeUri))
                for (i in 0 until files.length()) {
                    val f = files.optJSONObject(i) ?: continue
                    val uri = f.optString("fileUri")
                    if (uri.isBlank()) continue
                    val values = ContentValues().apply {
                        put("file_uri", uri)
                        put("tree_uri", treeUri)
                        put("document_id", f.optString("documentId"))
                        put("display_name", f.optString("displayName"))
                        put("relative_path_cipher", LocalCipher.encrypt(f.optString("relativePath")))
                        put("mime", f.optString("mime"))
                        put("size", f.optLong("size", 0L))
                        put("last_modified", f.optLong("lastModified", 0L))
                        put("media_type", f.optString("mediaType"))
                        put("title_guess", f.optString("titleGuess"))
                        put("year_guess", f.optInt("yearGuess", 0))
                        put("season_guess", f.optInt("seasonGuess", 0))
                        put("episode_guess", f.optInt("episodeGuess", 0))
                        put("indexed_at", now)
                    }
                    db.insertWithOnConflict("local_files", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            Log.w(TAG, "replaceLocalFiles failed: ${e.message.orEmpty()}")
        }
    }

    fun getLocalFiles(): JSONArray {
        val out = JSONArray()
        val db = helper.openWritableSafe() ?: return out
        try {
            db.rawQuery("SELECT file_uri, tree_uri, document_id, display_name, relative_path_cipher, mime, size, last_modified, media_type, title_guess, year_guess, season_guess, episode_guess FROM local_files ORDER BY display_name COLLATE NOCASE", null).use { c ->
                while (c.moveToNext()) {
                    out.put(JSONObject()
                        .put("fileUri", c.getString(0))
                        .put("treeUri", c.getString(1))
                        .put("documentId", c.getString(2) ?: "")
                        .put("displayName", c.getString(3) ?: "")
                        .put("relativePath", LocalCipher.decrypt(c.getString(4)) ?: "")
                        .put("mime", c.getString(5) ?: "")
                        .put("size", c.getLong(6))
                        .put("lastModified", c.getLong(7))
                        .put("mediaType", c.getString(8) ?: "")
                        .put("titleGuess", c.getString(9) ?: "")
                        .put("yearGuess", c.getInt(10))
                        .put("seasonGuess", c.getInt(11))
                        .put("episodeGuess", c.getInt(12)))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "getLocalFiles failed: ${e.message.orEmpty()}")
        }
        return out
    }

    fun replaceLocalMappings(accountKey: String, mappings: JSONArray) {
        val db = helper.openWritableSafe() ?: return
        val now = System.currentTimeMillis()
        try {
            db.beginTransaction()
            try {
                db.delete("local_mappings", "account_key=?", arrayOf(accountKey))
                for (i in 0 until mappings.length()) {
                    val m = mappings.optJSONObject(i) ?: continue
                    val itemId = m.optString("itemId")
                    val fileUri = m.optString("localFileUri")
                    if (itemId.isBlank() || fileUri.isBlank()) continue
                    val v = ContentValues().apply {
                        put("account_key", accountKey)
                        put("item_id", itemId)
                        put("local_file_uri", fileUri)
                        put("match_method", m.optString("matchMethod"))
                        put("verified", if (m.optBoolean("verified", false)) 1 else 0)
                        put("confidence", m.optDouble("confidence", 0.0))
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("local_mappings", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            Log.w(TAG, "replaceLocalMappings failed: ${e.message.orEmpty()}")
        }
    }

    fun getAllItemMetadata(accountKey: String): JSONArray {
        val out = JSONArray()
        val db = helper.openWritableSafe() ?: return out
        try {
            db.rawQuery("SELECT item_id, name, original_title, original_filename, year, item_type, series_id, series_name, season_number, episode_number, runtime_ticks, raw_cipher FROM items WHERE account_key=?",
                arrayOf(accountKey)).use { c ->
                while (c.moveToNext()) {
                    val rawCipher = c.getString(11)
                    val decrypted = LocalCipher.decrypt(rawCipher)
                    val raw = if (!decrypted.isNullOrBlank()) try { JSONObject(decrypted) } catch (_: Exception) { null } else null
                    val filename = LocalCipher.decrypt(c.getString(3)).orEmpty().ifBlank {
                        raw?.optString("Path").orEmpty().substringAfterLast('/').substringAfterLast('\\')
                    }
                    val path = raw?.optString("Path").orEmpty().ifBlank {
                        raw?.optJSONArray("MediaSources")?.optJSONObject(0)?.optString("Path").orEmpty()
                    }
                    out.put(JSONObject()
                        .put("itemId", c.getString(0))
                        .put("name", c.getString(1) ?: "")
                        .put("originalTitle", c.getString(2) ?: "")
                        .put("originalFilename", filename)
                        .put("path", path)
                        .put("year", c.getInt(4))
                        .put("type", c.getString(5) ?: "")
                        .put("seriesId", c.getString(6) ?: "")
                        .put("seriesName", c.getString(7) ?: "")
                        .put("seasonNumber", c.getInt(8))
                        .put("episodeNumber", c.getInt(9))
                        .put("runtimeTicks", c.getLong(10)))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "getAllItemMetadata failed: ${e.message.orEmpty()}")
        }
        return out
    }

    fun getLocalMappings(accountKey: String): JSONArray {
        val out = JSONArray()
        val db = helper.openWritableSafe() ?: return out
        try {
            db.rawQuery("SELECT item_id, local_file_uri, match_method, verified, confidence FROM local_mappings WHERE account_key=?", arrayOf(accountKey)).use { c ->
                while (c.moveToNext()) {
                    out.put(JSONObject()
                        .put("itemId", c.getString(0))
                        .put("localFileUri", c.getString(1))
                        .put("matchMethod", c.getString(2))
                        .put("verified", c.getInt(3) != 0)
                        .put("confidence", c.getDouble(4)))
                }
            }
        } catch (_: Exception) { }
        return out
    }

    fun findLocalFileForItem(accountKey: String, itemId: String): String? {
        val db = helper.openWritableSafe() ?: return null
        return try {
            db.rawQuery("SELECT local_file_uri FROM local_mappings WHERE account_key=? AND item_id=? LIMIT 1", arrayOf(accountKey, itemId)).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) { null }
    }

    // ----------------------------------------------------------- offline library

    fun getOfflineLibrary(accountKey: String): JSONObject {
        val result = JSONObject()
        val directories = getLocalDirectories()
        val groups = LinkedHashMap<String, JSONObject>()
        val allItems = JSONArray()
        var localCount = 0
        var matchedCount = 0
        var unmatchedCount = 0
        var verifiedCount = 0
        var lastScan = 0L
        var accessError = ""
        val db = helper.openWritableSafe()
        if (db != null) {
            try {
                // Library names map for grouping.
                val libraryNames = mutableMapOf<String, String>()
                db.rawQuery("SELECT library_id, name FROM libraries WHERE account_key=?", arrayOf(accountKey)).use { c ->
                    while (c.moveToNext()) libraryNames[c.getString(0)] = c.getString(1) ?: "Library"
                }
                val sql = "SELECT f.file_uri, f.tree_uri, f.display_name, f.relative_path_cipher, f.mime, f.size, " +
                    "f.media_type, f.title_guess, f.year_guess, f.season_guess, f.episode_guess, " +
                    "m.item_id, m.match_method, m.verified, m.confidence, " +
                    "i.raw_cipher, i.name, i.item_type, i.library_id, i.series_name, i.season_number, i.episode_number, " +
                    "i.runtime_ticks, i.image_tags, i.overview_cipher, " +
                    "p.position_ticks, p.runtime_ticks AS pruntime, p.completed, p.pending " +
                    "FROM local_files f " +
                    "LEFT JOIN local_mappings m ON m.local_file_uri=f.file_uri AND m.account_key=? " +
                    "LEFT JOIN items i ON i.account_key=m.account_key AND i.item_id=m.item_id " +
                    "LEFT JOIN playback_state p ON p.account_key=m.account_key AND p.item_id=m.item_id " +
                    "ORDER BY i.library_id, f.display_name COLLATE NOCASE"
                db.rawQuery(sql, arrayOf(accountKey)).use { c ->
                    while (c.moveToNext()) {
                        localCount++
                        val fileUri = c.getString(0)
                        val treeUri = c.getString(1)
                        val displayName = c.getString(2) ?: "Media file"
                        val relPath = LocalCipher.decrypt(c.getString(3)) ?: displayName
                        val mime = c.getString(4) ?: ""
                        val size = c.getLong(5)
                        val mediaType = c.getString(6) ?: "video"
                        val itemId = c.getString(11)
                        val matched = !itemId.isNullOrBlank() && !c.isNull(15)
                        val verified = !c.isNull(13) && c.getInt(13) != 0
                        val rawCipher = c.getString(15)
                        val rawDecrypted = LocalCipher.decrypt(rawCipher)
                        val raw = if (!rawDecrypted.isNullOrBlank()) try { JSONObject(rawDecrypted) } catch (_: Exception) { null } else null
                        val obj: JSONObject
                        if (matched && raw != null) {
                            matchedCount++
                            if (verified) verifiedCount++
                            obj = raw
                            obj.put("_offlineMatched", true)
                            obj.put("_matchVerified", verified)
                            obj.put("_matchMethod", c.getString(12) ?: "")
                            obj.put("_metadataAvailable", true)
                        } else {
                            unmatchedCount++
                            obj = JSONObject()
                            obj.put("Id", "local:" + ArtworkStore.sha256(fileUri).take(24))
                            obj.put("Name", displayName.substringBeforeLast('.').ifBlank { displayName })
                            obj.put("Type", if (mediaType == "audio") "Audio" else "Video")
                            obj.put("MediaType", if (mediaType == "audio") "Audio" else "Video")
                            obj.put("_offlineMatched", false)
                            obj.put("_matchVerified", false)
                            obj.put("_metadataAvailable", false)
                            obj.put("_offlineLabel", "Local file · metadata not matched")
                            if (c.getInt(8) > 0) obj.put("ProductionYear", c.getInt(8))
                        }
                        obj.put("_localUri", fileUri)
                        obj.put("_localTreeUri", treeUri)
                        obj.put("_localRelativePath", relPath)
                        obj.put("_localMime", mime)
                        obj.put("_localSize", size)
                        obj.put("_localTitleGuess", c.getString(7) ?: "")
                        obj.put("_isLocal", true)
                        obj.put("_offlineCached", matched)
                        val ud = obj.optJSONObject("UserData") ?: JSONObject()
                        if (!c.isNull(25)) {
                            val pos = c.getLong(25)
                            ud.put("PlaybackPositionTicks", pos)
                            ud.put("Played", !c.isNull(27) && c.getInt(27) != 0)
                            obj.put("UserData", ud)
                            obj.put("_offlineResumeTicks", pos)
                        }
                        val libId = if (!c.isNull(18)) c.getString(18) ?: "" else ""
                        val groupKey = if (matched && libId.isNotBlank()) libId else "_unmatched"
                        val groupName = if (groupKey == "_unmatched") {
                            "Unmatched local files"
                        } else libraryNames[libId] ?: "Library"
                        val group = groups.getOrPut(groupKey) {
                            JSONObject().apply {
                                put("libraryId", groupKey)
                                put("name", groupName)
                                put("unmatched", groupKey == "_unmatched")
                                put("items", JSONArray())
                            }
                        }
                        group.getJSONArray("items").put(obj)
                        allItems.put(obj)
                    }
                }
                for (d in 0 until directories.length()) {
                    val dir = directories.optJSONObject(d) ?: continue
                    val scan = dir.optLong("lastScanAt", 0L)
                    if (scan > lastScan) lastScan = scan
                    if (!dir.optBoolean("accessible", true) && accessError.isBlank()) {
                        accessError = dir.optString("lastError")
                    }
                }
            } catch (e: Exception) {
                accessError = e.message.orEmpty()
                Log.w(TAG, "getOfflineLibrary failed: $accessError")
            }
        }
        val stats = JSONObject()
            .put("localFileCount", localCount)
            .put("matchedCount", matchedCount)
            .put("unmatchedCount", unmatchedCount)
            .put("verifiedMatchCount", verifiedCount)
            .put("cachedItemCount", countItems(accountKey))
            .put("cachedLibraryCount", getLibraries(accountKey).length())
            .put("pendingPlaybackCount", pendingPlaybackCount(accountKey))
            .put("directoryCount", directories.length())
            .put("accessibleDirectoryCount", (0 until directories.length()).count { directories.optJSONObject(it)?.optBoolean("accessible", true) == true })
            .put("artworkCacheBytes", artworkStore?.sizeBytes() ?: 0L)
            .put("databaseBytes", databaseSizeBytes())
            .put("lastScanAt", lastScan)
            .put("lastLibrarySyncAt", getMeta("last_library_sync:$accountKey").toLongOrNull() ?: 0L)
            .put("lastResumeSyncAt", getMeta("last_resume_sync:$accountKey").toLongOrNull() ?: 0L)
            .put("lastSyncAt", getMeta("last_sync:$accountKey").toLongOrNull() ?: 0L)
            .put("databaseError", helper.lastError)
            .put("accessError", accessError)
        val groupArray = JSONArray()
        for (group in groups.values) groupArray.put(group)
        result.put("accountKey", accountKey)
        result.put("directories", directories)
        result.put("stats", stats)
        result.put("groups", groupArray)
        result.put("items", allItems)
        result.put("generatedAt", System.currentTimeMillis())
        return result
    }

    fun getCachedHome(accountKey: String): JSONObject {
        val libs = getLibraries(accountKey)
        val cw = loadContinueWatching(accountKey)
        val itemCount = countItems(accountKey)
        val hasCache = libs.length() > 0 || cw.length() > 0 || itemCount > 0
        return JSONObject()
            .put("accountKey", accountKey)
            .put("hasCache", hasCache)
            .put("librariesCount", libs.length())
            .put("itemsCount", itemCount)
            .put("continueWatching", cw)
            .put("pendingPlaybackCount", pendingPlaybackCount(accountKey))
            .put("lastSyncAt", getMeta("last_sync:$accountKey").toLongOrNull() ?: 0L)
            .put("lastResumeSyncAt", getMeta("last_resume_sync:$accountKey").toLongOrNull() ?: 0L)
    }

    fun databaseSizeBytes(): Long {
        return try {
            val f = appContext.getDatabasePath(LauncherDatabase.DATABASE_NAME)
            if (f.exists()) f.length() else 0L
        } catch (_: Exception) { 0L }
    }

    fun backupDatabase(tag: String): File? = helper.backupDatabaseFile(tag)

    fun close() {
        helper.closeSafe()
    }

    private fun isFolderType(type: String): Boolean = type in setOf(
        "Folder", "CollectionFolder", "Series", "Season", "BoxSet", "MusicArtist", "MusicAlbum", "PhotoAlbum", "Playlist"
    )

    private fun parseEmbyDate(raw: String): Long {
        if (raw.isBlank()) return 0L
        return try {
            val pattern = if (raw.contains('.')) "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'" else "yyyy-MM-dd'T'HH:mm:ss'Z'"
            val format = SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            format.parse(raw)?.time ?: 0L
        } catch (_: Exception) {
            try {
                val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                format.parse(raw)?.time ?: 0L
            } catch (_: Exception) { 0L }
        }
    }

    // ------------------------------------------------------------ Smart Chapters
    // Application-owned chapters, isolated by account_key and never touching Emby chapter metadata.

    fun getSmartChapters(accountKey: String, itemId: String): List<SmartChapter> {
        val db = helper.openWritableSafe() ?: return emptyList()
        return try {
            db.rawQuery(
                "SELECT chapter_id, start_ms, end_ms, title, category, confidence, source, user_edited, " +
                    "analysis_version, created_at, updated_at FROM smart_chapters " +
                    "WHERE account_key=? AND item_id=? ORDER BY start_ms ASC",
                arrayOf(accountKey, itemId)
            ).use { c ->
                val out = mutableListOf<SmartChapter>()
                while (c.moveToNext()) {
                    out.add(
                        SmartChapter(
                            chapterId = c.getString(0).orEmpty(),
                            accountKey = accountKey,
                            itemId = itemId,
                            startMs = c.getLong(1),
                            endMs = if (c.isNull(2)) null else c.getLong(2),
                            title = c.getString(3).orEmpty(),
                            category = c.getString(4).orEmpty(),
                            confidence = c.getDouble(5).toFloat(),
                            source = c.getString(6).orEmpty().ifBlank { "auto" },
                            userEdited = c.getInt(7) != 0,
                            analysisVersion = c.getInt(8),
                            createdAt = c.getLong(9),
                            updatedAt = c.getLong(10)
                        )
                    )
                }
                out
            }
        } catch (e: Exception) {
            Log.w(TAG, "getSmartChapters failed: ${e.message.orEmpty()}")
            emptyList()
        }
    }

    fun saveSmartChapters(accountKey: String, itemId: String, chapters: List<SmartChapter>) {
        val db = helper.openWritableSafe() ?: return
        val now = System.currentTimeMillis()
        try {
            db.beginTransaction()
            try {
                // Delete only non-user-edited generated chapters; preserve manual/edited ones.
                db.delete(
                    "smart_chapters",
                    "account_key=? AND item_id=? AND user_edited=0 AND source='auto'",
                    arrayOf(accountKey, itemId)
                )
                for (chapter in chapters) {
                    if (chapter.userEdited || chapter.isManual) continue
                    val values = ContentValues().apply {
                        put("account_key", accountKey)
                        put("item_id", itemId)
                        put("chapter_id", chapter.chapterId)
                        put("start_ms", chapter.startMs)
                        put("end_ms", chapter.endMs)
                        put("title", chapter.title)
                        put("category", chapter.category)
                        put("confidence", chapter.confidence)
                        put("source", "auto")
                        put("user_edited", 0)
                        put("analysis_version", chapter.analysisVersion)
                        put("created_at", if (chapter.createdAt > 0L) chapter.createdAt else now)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("smart_chapters", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            Log.w(TAG, "saveSmartChapters failed: ${e.message.orEmpty()}")
        }
    }

    fun upsertSmartChapter(chapter: SmartChapter): Boolean {
        val db = helper.openWritableSafe() ?: return false
        val now = System.currentTimeMillis()
        return try {
            val values = ContentValues().apply {
                put("account_key", chapter.accountKey)
                put("item_id", chapter.itemId)
                put("chapter_id", chapter.chapterId)
                put("start_ms", chapter.startMs)
                put("end_ms", chapter.endMs)
                put("title", chapter.title)
                put("category", chapter.category)
                put("confidence", chapter.confidence)
                put("source", chapter.source)
                put("user_edited", if (chapter.userEdited || chapter.isManual) 1 else 0)
                put("analysis_version", chapter.analysisVersion)
                put("created_at", if (chapter.createdAt > 0L) chapter.createdAt else now)
                put("updated_at", now)
            }
            db.insertWithOnConflict("smart_chapters", null, values, SQLiteDatabase.CONFLICT_REPLACE) >= 0L
        } catch (e: Exception) {
            Log.w(TAG, "upsertSmartChapter failed: ${e.message.orEmpty()}")
            false
        }
    }

    fun deleteSmartChapter(accountKey: String, itemId: String, chapterId: String): Boolean {
        val db = helper.openWritableSafe() ?: return false
        return try {
            db.delete(
                "smart_chapters",
                "account_key=? AND item_id=? AND chapter_id=?",
                arrayOf(accountKey, itemId, chapterId)
            ) > 0
        } catch (e: Exception) {
            Log.w(TAG, "deleteSmartChapter failed: ${e.message.orEmpty()}")
            false
        }
    }

    data class SmartAnalysisRecord(
        val status: String,
        val settingsHash: String,
        val analysisVersion: Int,
        val processedMs: Long,
        val durationMs: Long,
        val error: String = ""
    )

    fun getSmartAnalysis(accountKey: String, itemId: String): SmartAnalysisRecord? {
        val db = helper.openWritableSafe() ?: return null
        return try {
            db.rawQuery(
                "SELECT status, settings_hash, analysis_version, processed_ms, duration_ms, error " +
                    "FROM smart_chapter_analysis WHERE account_key=? AND item_id=?",
                arrayOf(accountKey, itemId)
            ).use { c ->
                if (!c.moveToFirst()) null else SmartAnalysisRecord(
                    status = c.getString(0).orEmpty(),
                    settingsHash = c.getString(1).orEmpty(),
                    analysisVersion = c.getInt(2),
                    processedMs = c.getLong(3),
                    durationMs = c.getLong(4),
                    error = c.getString(5).orEmpty()
                )
            }
        } catch (_: Exception) { null }
    }

    fun setSmartAnalysis(
        accountKey: String,
        itemId: String,
        status: String,
        settingsHash: String = "",
        analysisVersion: Int = SmartChaptersSettings.ANALYSIS_VERSION,
        processedMs: Long = 0L,
        durationMs: Long = 0L,
        error: String = ""
    ) {
        val db = helper.openWritableSafe() ?: return
        val values = ContentValues().apply {
            put("account_key", accountKey)
            put("item_id", itemId)
            put("status", status)
            put("settings_hash", settingsHash)
            put("analysis_version", analysisVersion)
            put("processed_ms", processedMs)
            put("duration_ms", durationMs)
            put("error", error)
            put("updated_at", System.currentTimeMillis())
        }
        try {
            db.insertWithOnConflict("smart_chapter_analysis", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (e: Exception) {
            Log.w(TAG, "setSmartAnalysis failed: ${e.message.orEmpty()}")
        }
    }

    fun clearSmartChaptersCache(accountKey: String? = null): Int {
        val db = helper.openWritableSafe() ?: return 0
        return try {
            val deleted = if (accountKey == null) {
                db.delete("smart_chapters", "source='auto' AND user_edited=0", null) +
                    db.delete("smart_chapter_analysis", null, null)
            } else {
                db.delete("smart_chapters", "account_key=? AND source='auto' AND user_edited=0", arrayOf(accountKey)) +
                    db.delete("smart_chapter_analysis", "account_key=?", arrayOf(accountKey))
            }
            deleted
        } catch (_: Exception) { 0 }
    }

    companion object {
        private const val TAG = "LauncherRepository"
    }
}
